package io.github.asterx5.kotlinspect.internal.capture

import io.github.asterx5.kotlinspect.CallState
import io.github.asterx5.kotlinspect.CapturedRequest
import io.github.asterx5.kotlinspect.CapturedResponse
import io.github.asterx5.kotlinspect.ExperimentalKotlinspectApi
import io.github.asterx5.kotlinspect.WebSocketCaptureHandle
import io.github.asterx5.kotlinspect.internal.CaptureExtras
import io.github.asterx5.kotlinspect.internal.Codecs
import io.github.asterx5.kotlinspect.internal.KotlinspectRuntime
import io.github.asterx5.kotlinspect.internal.RecordSources
import io.github.asterx5.kotlinspect.internal.ResolvedConfig
import io.github.asterx5.kotlinspect.internal.capture.IngestCapture.Companion.contentType
import io.github.asterx5.kotlinspect.internal.db.MessageDirections
import io.github.asterx5.kotlinspect.internal.db.MessageEntity
import io.github.asterx5.kotlinspect.internal.db.MessageTypes
import io.github.asterx5.kotlinspect.internal.db.RecordEntity
import io.github.asterx5.kotlinspect.internal.fillFrom
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Builds stored WebSocket messages: text redacted and truncated like bodies, binary as a size. */
internal object SocketMessages {
    /** Text kept per message (or the body limit, when lower). */
    const val MAX_TEXT_BYTES: Long = 32L * 1024

    fun text(direction: String, text: String, at: Long, config: ResolvedConfig): MessageEntity =
        textBytes(direction, text.encodeToByteArray(), at, config, whole = text)

    /** [whole] is the decoded text when the caller already has it. */
    fun textBytes(direction: String, data: ByteArray, at: Long, config: ResolvedConfig, whole: String? = null): MessageEntity {
        val limit = minOf(config.maxBodyBytes, MAX_TEXT_BYTES).coerceAtLeast(0).toInt()
        val truncated = data.size > limit
        var stored = when {
            !truncated -> whole ?: data.decodeToString()
            // A cut inside a multi-byte character decodes to a trailing replacement char; drop it.
            else -> data.decodeToString(0, limit).let { if (it.endsWith('�')) it.dropLast(1) else it }
        }
        stored = BodyCapture.redact(stored, null, config.bodyRedactors, isRequest = direction == MessageDirections.SENT)
        return MessageEntity(
            recordId = "",
            timestamp = at,
            direction = direction,
            type = MessageTypes.TEXT,
            payload = stored,
            size = data.size.toLong(),
            truncated = truncated,
        )
    }

    fun binary(direction: String, size: Long, at: Long): MessageEntity = MessageEntity(
        recordId = "",
        timestamp = at,
        direction = direction,
        type = MessageTypes.BINARY,
        payload = null,
        size = size.coerceAtLeast(0),
    )

    fun close(direction: String, code: Int?, reason: String?, at: Long): MessageEntity = MessageEntity(
        recordId = "",
        timestamp = at,
        direction = direction,
        type = MessageTypes.CLOSE,
        payload = reason?.takeIf { it.isNotEmpty() },
        size = 0,
        closeCode = code,
    )
}

/**
 * One WebSocket connection reported through [io.github.asterx5.kotlinspect.KotlinspectIngest]
 * (the OkHttp and Swift adapters). Like [IngestCapture], calls copy their arguments and queue
 * the work on the runtime's op loop; the record state below is owned by that loop.
 *
 * When another source already records the same handshake (Ktor running on OkHttp with the
 * Kotlinspect WebSocket factory), this capture is a shadow: the outer record keeps the messages
 * and only gains this one's details.
 */
@OptIn(ExperimentalKotlinspectApi::class, ExperimentalAtomicApi::class)
internal class IngestWebSocketCapture private constructor(private val runtime: KotlinspectRuntime) : WebSocketCaptureHandle {
    private val ended = AtomicBoolean(false)

    // Op loop state.
    private var record: RecordEntity? = null
    private var shadowOf: String? = null
    private var protocol: String? = null

    override fun opened(response: CapturedResponse) {
        if (ended.load()) return
        guard {
            val headers = response.headers.map { it.name to it.value }
            val at = runtime.clock()
            runtime.enqueue {
                protocol = protocol ?: response.httpVersion
                val current = record ?: return@enqueue
                val updated = current.withResponse(response, headers, runtime.config, at)
                record = updated
                runtime.updateInLoop(updated)
            }
        }
    }

    override fun sentText(text: String) = message { SocketMessages.text(MessageDirections.SENT, text, runtime.clock(), runtime.config) }

    override fun sentBinary(size: Long) = message { SocketMessages.binary(MessageDirections.SENT, size, runtime.clock()) }

    override fun receivedText(text: String) = message { SocketMessages.text(MessageDirections.RECEIVED, text, runtime.clock(), runtime.config) }

    override fun receivedBinary(size: Long) = message { SocketMessages.binary(MessageDirections.RECEIVED, size, runtime.clock()) }

    override fun sentClose(code: Int, reason: String?) = message { SocketMessages.close(MessageDirections.SENT, code, reason, runtime.clock()) }

    override fun receivedClose(code: Int, reason: String?) = message { SocketMessages.close(MessageDirections.RECEIVED, code, reason, runtime.clock()) }

    private inline fun message(crossinline build: () -> MessageEntity) {
        if (ended.load()) return
        guard {
            val message = build()
            runtime.enqueue {
                val id = record?.id ?: return@enqueue
                runtime.addMessageInLoop(message.copy(recordId = id))
            }
        }
    }

    override fun closed(code: Int?, reason: String?) = end { current, at ->
        finish(current.copy(closeCode = code, closeReason = reason?.takeIf { it.isNotEmpty() }), CallState.Complete, null, at)
    }

    override fun failed(error: String, response: CapturedResponse?) {
        val headers = response?.headers?.map { it.name to it.value }
        end { current, at ->
            val withResponse = if (response != null && current.statusCode == null) {
                current.withResponse(response, headers.orEmpty(), runtime.config, at)
            } else {
                current
            }
            finish(withResponse, CallState.Failed, error.ifBlank { "Failed" }, at)
        }
    }

    override fun cancelled() = end { current, at -> finish(current, CallState.Cancelled, "Cancelled", at) }

    private inline fun end(crossinline block: suspend (RecordEntity, Long) -> Unit) {
        if (!ended.compareAndSet(expectedValue = false, newValue = true)) return
        guard {
            val at = runtime.clock()
            runtime.enqueue {
                val current = record
                if (current == null) {
                    shadowOf?.let { runtime.fillRecord(it, CaptureExtras(protocol = protocol)) }
                    return@enqueue
                }
                block(current, at)
            }
        }
    }

    private suspend fun finish(current: RecordEntity, state: CallState, error: String?, at: Long) {
        val done = current.fillFrom(CaptureExtras(protocol = protocol)).copy(
            state = state.name,
            completedAt = at,
            durationMs = (at - current.startedAt).coerceAtLeast(0),
            error = error ?: current.error,
        )
        record = done
        runtime.finishInLoop(done)
    }

    /** Never lets a failure reach the host app. */
    private inline fun guard(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            IngestCapture.warnOnce("A WebSocket capture callback failed: ${e.message ?: e::class.simpleName}")
        }
    }

    companion object {
        /** Returned while Kotlinspect is disabled: shared and inert. */
        val Noop: WebSocketCaptureHandle = object : WebSocketCaptureHandle {
            override fun opened(response: CapturedResponse) = Unit
            override fun sentText(text: String) = Unit
            override fun sentBinary(size: Long) = Unit
            override fun receivedText(text: String) = Unit
            override fun receivedBinary(size: Long) = Unit
            override fun sentClose(code: Int, reason: String?) = Unit
            override fun receivedClose(code: Int, reason: String?) = Unit
            override fun closed(code: Int?, reason: String?) = Unit
            override fun failed(error: String, response: CapturedResponse?) = Unit
            override fun cancelled() = Unit
        }

        fun begin(runtime: KotlinspectRuntime, request: CapturedRequest, source: String, sessionRef: String?): WebSocketCaptureHandle = try {
            val capture = IngestWebSocketCapture(runtime)
            val url = request.url
            val headers = request.headers.map { it.name to it.value }
            val startedAt = request.startedAtEpochMillis
            runtime.enqueue {
                val outer = runtime.claimOuter(source, "GET", url, startedAt)
                if (outer != null) {
                    capture.shadowOf = outer
                    return@enqueue
                }
                val record = IngestCapture.buildRecord(
                    config = runtime.config,
                    source = source,
                    method = "GET",
                    rawUrl = url,
                    headers = headers,
                    body = null,
                    startedAt = startedAt,
                    operationName = null,
                    kind = RecordSources.KIND_WEBSOCKET,
                )
                if (record == null) {
                    IngestCapture.warnOnce("Ignored a WebSocket with an invalid URL: $url")
                    return@enqueue
                }
                capture.record = record
                runtime.beginInLoop(record, sessionRef)
            }
            capture
        } catch (e: Throwable) {
            IngestCapture.warnOnce("Could not start a WebSocket capture: ${e.message ?: e::class.simpleName}")
            Noop
        }
    }
}

/** The handshake response applied to a WebSocket record. */
internal fun RecordEntity.withResponse(
    response: CapturedResponse,
    headers: List<Pair<String, String>>,
    config: ResolvedConfig,
    at: Long,
): RecordEntity = copy(
    statusCode = response.statusCode,
    statusText = response.statusText,
    protocol = response.httpVersion ?: protocol,
    responseHeaders = Codecs.encodeHeaders(config.redaction.headers(headers)),
    responseContentType = headers.contentType(),
    responseStartedAt = at,
)
