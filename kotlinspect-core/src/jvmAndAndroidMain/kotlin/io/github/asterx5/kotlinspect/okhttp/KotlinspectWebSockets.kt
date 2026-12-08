@file:JvmName("KotlinspectOkHttpWebSockets")
@file:OptIn(ExperimentalKotlinspectApi::class)

package io.github.asterx5.kotlinspect.okhttp

import io.github.asterx5.kotlinspect.CaptureSource
import io.github.asterx5.kotlinspect.CapturedRequest
import io.github.asterx5.kotlinspect.CapturedResponse
import io.github.asterx5.kotlinspect.ExperimentalKotlinspectApi
import io.github.asterx5.kotlinspect.KotlinspectIngest
import io.github.asterx5.kotlinspect.WebSocketCaptureHandle
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Records the WebSockets it opens in Kotlinspect: the handshake, every message sent and
 * received, and how the connection ended. Wrap the OkHttp client (or any [WebSocket.Factory])
 * and open sockets through it:
 *
 * ```
 * val sockets = okHttpClient.kotlinspectWebSockets()
 * val ws = sockets.newWebSocket(request, listener)
 * ```
 *
 * The returned socket and the socket passed to the listener are the same wrapper, which records
 * sends and forwards everything to OkHttp's socket. It is free when Kotlinspect is disabled
 * (release builds): the factory then returns OkHttp's own socket and listener calls go straight
 * through. Ktor's WebSockets don't need this: the Ktor plugin records them.
 *
 * @param sessionId pins every socket opened through this factory to a session (an id or a name);
 * null records into the current session. A request tagged with [kotlinspectSession] wins.
 */
public class KotlinspectWebSocketFactory @JvmOverloads constructor(
    private val delegate: WebSocket.Factory,
    private val sessionId: String? = null,
) : WebSocket.Factory {

    override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
        if (!KotlinspectIngest.isEnabled) return delegate.newWebSocket(request, listener)
        val handle = safely { begin(request) } ?: return delegate.newWebSocket(request, listener)
        // Tagged so the Kotlinspect interceptor, if the client has it, leaves the handshake to us.
        val tagged = safely { request.newBuilder().tag(KotlinspectWebSocketTag::class.java, KotlinspectWebSocketTag).build() } ?: request
        val socket = RecordingWebSocket(handle)
        val real = delegate.newWebSocket(tagged, RecordingListener(listener, socket, handle))
        socket.attach(real)
        return socket
    }

    private fun begin(request: Request): WebSocketCaptureHandle {
        val session = request.tag(KotlinspectSessionTag::class.java)?.sessionId ?: sessionId
        return KotlinspectIngest.beginWebSocket(
            CapturedRequest(
                method = request.method,
                url = webSocketUrl(request.url.toString()),
                headers = request.headers.captured(),
                body = null,
                startedAtEpochMillis = System.currentTimeMillis(),
            ),
            CaptureSource.OKHTTP,
            sessionId = session,
        )
    }
}

/** A [KotlinspectWebSocketFactory] over this client (or factory). */
@JvmOverloads
public fun WebSocket.Factory.kotlinspectWebSockets(sessionId: String? = null): WebSocket.Factory =
    KotlinspectWebSocketFactory(this, sessionId)

/** Marks a handshake that [KotlinspectWebSocketFactory] records itself. */
internal object KotlinspectWebSocketTag

/** OkHttp keeps WebSocket URLs as http(s); show them as the ws(s) URLs apps wrote. */
internal fun webSocketUrl(url: String): String = when {
    url.startsWith("https://", ignoreCase = true) -> "wss://" + url.substring(8)
    url.startsWith("http://", ignoreCase = true) -> "ws://" + url.substring(7)
    else -> url
}

/** OkHttp's socket, recording what the app sends. Set by the factory or the first callback. */
private class RecordingWebSocket(private val handle: WebSocketCaptureHandle) : WebSocket {
    @Volatile
    private var real: WebSocket? = null

    fun attach(socket: WebSocket) {
        if (real == null) real = socket
    }

    private val socket: WebSocket get() = checkNotNull(real) { "WebSocket used before it was created" }

    override fun request(): Request = socket.request()

    override fun queueSize(): Long = socket.queueSize()

    override fun send(text: String): Boolean = socket.send(text).also { if (it) safely { handle.sentText(text) } }

    override fun send(bytes: ByteString): Boolean = socket.send(bytes).also { if (it) safely { handle.sentBinary(bytes.size.toLong()) } }

    override fun close(code: Int, reason: String?): Boolean =
        socket.close(code, reason).also { if (it) safely { handle.sentClose(code, reason) } }

    override fun cancel() {
        socket.cancel()
        safely { handle.cancelled() }
    }
}

/** Records the socket's events, then passes them to the app's listener with the recording socket. */
private class RecordingListener(
    private val app: WebSocketListener,
    private val socket: RecordingWebSocket,
    private val handle: WebSocketCaptureHandle,
) : WebSocketListener() {
    override fun onOpen(webSocket: WebSocket, response: Response) {
        socket.attach(webSocket)
        safely { handle.opened(response.captured()) }
        app.onOpen(socket, response)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        safely { handle.receivedText(text) }
        app.onMessage(socket, text)
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        safely { handle.receivedBinary(bytes.size.toLong()) }
        app.onMessage(socket, bytes)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        safely { handle.receivedClose(code, reason) }
        app.onClosing(socket, code, reason)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        safely { handle.closed(code, reason) }
        app.onClosed(socket, code, reason)
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        safely {
            val error = t.message?.let { "${t::class.java.simpleName}: $it" } ?: t::class.java.simpleName
            handle.failed(error, response?.captured())
        }
        app.onFailure(socket, t, response)
    }
}

private fun Response.captured(): CapturedResponse = CapturedResponse(
    statusCode = code,
    statusText = message.ifBlank { null },
    headers = headers.captured(),
    httpVersion = protocol.toString(),
)
