package io.github.asterx5.kotlinspect.internal

import io.github.asterx5.kotlinspect.BodyRedactor
import io.github.asterx5.kotlinspect.HeaderRedactor
import io.github.asterx5.kotlinspect.KotlinspectConfigBuilder
import io.github.asterx5.kotlinspect.RetentionPolicy
import io.github.asterx5.kotlinspect.SessionPolicy
import io.github.asterx5.kotlinspect.ToastFilter
import io.github.asterx5.kotlinspect.internal.capture.GraphQl
import io.github.asterx5.kotlinspect.internal.capture.Redaction
import io.github.asterx5.kotlinspect.internal.db.KIND_WEBSOCKET
import io.github.asterx5.kotlinspect.internal.db.KeyValueEntity
import io.github.asterx5.kotlinspect.internal.db.KotlinspectStore
import io.github.asterx5.kotlinspect.internal.db.LogEntity
import io.github.asterx5.kotlinspect.internal.db.MessageDirections
import io.github.asterx5.kotlinspect.internal.db.MessageEntity
import io.github.asterx5.kotlinspect.internal.db.MessageTypes
import io.github.asterx5.kotlog.KotlogEntry
import io.github.asterx5.kotlinspect.internal.db.RecordEntity
import io.github.asterx5.kotlinspect.internal.db.SessionEntity
import io.ktor.util.date.getTimeMillis
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.uuid.Uuid

/** Immutable snapshot of [KotlinspectConfigBuilder]. */
internal data class ResolvedConfig(
    val enabled: Boolean,
    val allowInRelease: Boolean,
    val sessionPolicy: SessionPolicy,
    val retention: RetentionPolicy,
    val maxBodyBytes: Long,
    val desktopAppName: String?,
    val dedupeNestedCaptures: Boolean,
    val redaction: Redaction,
    val bodyRedactors: List<BodyRedactor>,
    val sessionRetention: Map<String, RetentionPolicy>,
    val bubbleEnabled: Boolean,
    val bubbleAutomatic: Boolean,
    val toastEnabled: Boolean,
    val toastFilter: ToastFilter,
    val toastDurationMillis: Long,
    val toastBatchWindowMillis: Long,
    val logsEnabled: Boolean,
    val maxLogs: Int,
    val showLogCount: Boolean,
) {
    companion object {
        fun from(b: KotlinspectConfigBuilder) = ResolvedConfig(
            enabled = b.enabled,
            allowInRelease = b.allowInRelease,
            sessionPolicy = b.sessionPolicy,
            retention = b.retention,
            maxBodyBytes = b.maxBodyBytes.coerceAtLeast(0),
            desktopAppName = b.desktopAppName,
            dedupeNestedCaptures = b.dedupeNestedCaptures,
            redaction = Redaction(b.redactedHeaders.toSet(), b.redactedQueryParameters.toSet(), b.headerRedactors.toList<HeaderRedactor>()),
            bodyRedactors = b.bodyRedactors.toList(),
            sessionRetention = b.sessionRetention.toMap(),
            bubbleEnabled = b.bubble.enabled,
            bubbleAutomatic = b.bubble.automatic,
            toastEnabled = b.toast.enabled,
            toastFilter = b.toast.filter,
            toastDurationMillis = b.toast.durationMillis,
            toastBatchWindowMillis = b.toast.batchWindowMillis,
            logsEnabled = b.logs.enabled,
            maxLogs = b.logs.maxCount.coerceAtLeast(0),
            showLogCount = b.bubble.showLogCount,
        )
    }
}

/** Values of [RecordEntity.source] and [RecordEntity.kind]. */
internal object RecordSources {
    /** The Ktor plugin. Stored as "http" before database version 3. */
    const val KTOR: String = "ktor"
    const val KIND_HTTP_CALL: String = "http.call"
    const val KIND_WEBSOCKET: String = io.github.asterx5.kotlinspect.internal.db.KIND_WEBSOCKET
}

/**
 * Where capture sources deliver records. Writes are applied in the order they are submitted, so
 * a source can submit a record and then any number of updates to it without awaiting.
 */
internal interface RecordSink {
    /** Stores a new record. [sessionName] picks a named session; null means the current one. */
    fun begin(record: RecordEntity, sessionName: String?)

    /** Replaces a record previously passed to [begin]. Its session is kept. */
    fun update(record: RecordEntity)

    /** Like [update], and announces the finished record to observers such as the toast. */
    fun finish(record: RecordEntity)
}

/** A producer of records, such as the Ktor plugin. Not public in v1. */
internal interface RecordSource {
    val id: String
}

internal class KotlinspectRuntime(
    config: ResolvedConfig,
    private val databaseFactory: () -> KotlinspectStore,
    val clock: () -> Long = ::getTimeMillis,
    context: CoroutineContext = Dispatchers.Default,
    private val retentionDelayMillis: Long = 1_500,
) : RecordSink {
    @Volatile
    var config: ResolvedConfig = config

    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + context)
    val database: KotlinspectStore by lazy(databaseFactory)

    private val ops = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val _currentSessionId = MutableStateFlow<String?>(null)
    val currentSessionId: StateFlow<String?> = _currentSessionId.asStateFlow()

    private val _completed = MutableSharedFlow<RecordEntity>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val completed: SharedFlow<RecordEntity> = _completed.asSharedFlow()

    val bubbleVisible: MutableStateFlow<Boolean> = MutableStateFlow(config.bubbleEnabled)

    // Owned by the op loop.
    private val sessionIdsByName = mutableMapOf<String, String>()
    private val recordSessions = mutableMapOf<String, String>()
    private var retentionJob: Job? = null

    fun start() {
        scope.launch {
            for (op in ops) {
                try {
                    op()
                } catch (e: Throwable) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Inspector failures must never affect the host app.
                }
            }
        }
        enqueue { initialize() }
        scope.launch { writeLogs() }
    }

    // region Logs

    private val logQueue = Channel<KotlogEntry>(Channel.UNLIMITED)

    /** Queues a Kotlog entry. Never blocks the caller; entries are written in batches. */
    fun log(entry: KotlogEntry) {
        val c = config
        if (c.enabled && c.logsEnabled) logQueue.trySend(entry)
    }

    private suspend fun writeLogs() {
        while (true) {
            val first = logQueue.receive()
            // Logs often come in bursts; gather them so they are written in one transaction.
            delay(LOG_BATCH_DELAY_MILLIS)
            val batch = mutableListOf(first)
            while (batch.size < MAX_LOG_BATCH) batch += logQueue.tryReceive().getOrNull() ?: break
            enqueue {
                val sessionId = currentOrDefault()
                val logs = database.logs()
                logs.insertAll(batch.map { it.toEntity(sessionId) })
                val max = config.maxLogs
                if (logs.countAll() > max) logs.trimTo(max)
            }
        }
    }

    private fun KotlogEntry.toEntity(sessionId: String) = LogEntity(
        sessionId = sessionId,
        timestamp = timestampMillis,
        level = level.name,
        tag = tag,
        layer = layer?.takeIf { it.isNotBlank() },
        message = if (message.length > MAX_LOG_MESSAGE) message.take(MAX_LOG_MESSAGE) + "…" else message,
        throwable = throwable,
    )

    // endregion

    fun close() {
        ops.close()
        scope.cancel()
    }

    fun enqueue(op: suspend () -> Unit) {
        ops.trySend(op)
    }

    /** Suspends until every operation submitted so far has run. */
    suspend fun awaitIdle() {
        val done = CompletableDeferred<Unit>()
        enqueue { done.complete(Unit) }
        done.await()
    }

    // region Sink

    override fun begin(record: RecordEntity, sessionName: String?) = enqueue {
        val sessionId = if (sessionName != null) findOrCreateSession(sessionName) else currentOrDefault()
        store(record, sessionId)
    }

    /**
     * Like [begin], but [sessionRef] may be a session id or a session name. Must run on the op
     * loop (inside [enqueue]).
     */
    suspend fun beginInLoop(record: RecordEntity, sessionRef: String?) {
        val sessionId = when {
            sessionRef == null -> currentOrDefault()
            database.sessions().get(sessionRef) != null -> sessionRef
            else -> findOrCreateSession(sessionRef)
        }
        store(record, sessionId)
    }

    private suspend fun store(record: RecordEntity, sessionId: String) {
        recordSessions[record.id] = sessionId
        derive(record)
        val stored = withDerived(record).copy(sessionId = sessionId)
        database.records().upsert(stored)
        if (stored.kind == KIND_WEBSOCKET) socketSnapshots[stored.id] = stored
        trackOuter(stored)
        adoptLateInner(stored)
    }

    override fun update(record: RecordEntity) = enqueue { write(record) }

    override fun finish(record: RecordEntity) = enqueue { finishInLoop(record) }

    /** [finish] for callers already on the op loop. */
    suspend fun finishInLoop(record: RecordEntity) {
        // A socket's last messages are stored before its final state.
        if (record.kind == KIND_WEBSOCKET) flushMessages(listOf(record.id))
        if (record.id in abandonedSockets) {
            forget(record.id)
            return
        }
        val stored = write(record)
        forget(record.id)
        _completed.tryEmit(stored)
        scheduleRetention()
    }

    /** Drops the op-loop state of a record that ended. */
    private fun forget(recordId: String) {
        recordSessions.remove(recordId)
        untrackOuter(recordId)
        untrackInner(recordId)
        mergedExtras.remove(recordId)
        derived.remove(recordId)
        socketStats.remove(recordId)
        socketSnapshots.remove(recordId)
        abandonedSockets.remove(recordId)
        pendingMessages.remove(recordId)
    }

    /** [update] for callers already on the op loop. */
    suspend fun updateInLoop(record: RecordEntity) {
        write(record)
    }

    private suspend fun write(record: RecordEntity): RecordEntity {
        if (record.id in abandonedSockets) return record
        val sessionId = recordSessions[record.id] ?: record.sessionId
        val merged = mergedExtras[record.id]?.let { record.fillFrom(it) } ?: record
        val stored = withDerived(merged).copy(sessionId = sessionId)
        database.records().upsert(stored)
        if (stored.kind == KIND_WEBSOCKET && stored.id in recordSessions) socketSnapshots[stored.id] = stored
        return stored
    }

    // endregion

    // region Derived details

    // Columns the runtime computes itself (GraphQL details, WebSocket counters). Capture sources
    // write whole record snapshots without them, so every write puts them back. Op loop only.

    private class Derived(val graphqlType: String?, val graphqlName: String?)

    private val derived = mutableMapOf<String, Derived>()

    private fun derive(record: RecordEntity) {
        if (record.kind != RecordSources.KIND_HTTP_CALL) return
        val operation = GraphQl.detect(record.url, record.requestContentType, record.requestBody) ?: return
        derived[record.id] = Derived(operation.type, operation.name)
    }

    private fun withDerived(record: RecordEntity): RecordEntity {
        var r = record
        derived[r.id]?.let { d ->
            r = r.copy(graphqlType = r.graphqlType ?: d.graphqlType, operationName = r.operationName ?: d.graphqlName)
        }
        // Errors are counted once the response body is final.
        if (r.graphqlType != null && r.graphqlErrors == null && r.state != CALL_PENDING && r.responseBody != null) {
            r = r.copy(graphqlErrors = GraphQl.errorCount(r.responseBody))
        }
        socketStats[r.id]?.let { s ->
            r = r.copy(
                messagesSent = s.sent,
                messagesReceived = s.received,
                messageBytes = s.bytes,
                messagesDropped = s.dropped,
                lastActivityAt = maxOf(s.lastActivityAt ?: 0, r.lastActivityAt ?: 0).takeIf { it > 0 },
            )
        }
        return r
    }

    // endregion

    // region WebSocket messages

    private class SocketStats {
        var sent = 0
        var received = 0
        var bytes = 0L
        var dropped = 0
        var stored = 0
        var lastActivityAt: Long? = null
    }

    // Owned by the op loop.
    private val socketStats = mutableMapOf<String, SocketStats>()
    private val socketSnapshots = mutableMapOf<String, RecordEntity>()
    private val pendingMessages = linkedMapOf<String, MutableList<MessageEntity>>()
    private val abandonedSockets = mutableSetOf<String>()
    private var flushScheduled = false

    /**
     * Records one message of an open WebSocket. Messages are written in batches (at most every
     * [MESSAGE_FLUSH_MILLIS]), so a busy socket cannot flood the database or the UI. Op loop only.
     */
    fun addMessageInLoop(message: MessageEntity) {
        val id = message.recordId
        if (id !in recordSessions || id in abandonedSockets) return
        val stats = socketStats.getOrPut(id) { SocketStats() }
        if (message.type != MessageTypes.CLOSE) {
            if (message.direction == MessageDirections.SENT) stats.sent++ else stats.received++
        }
        stats.bytes += message.payload?.length ?: 0
        stats.lastActivityAt = maxOf(stats.lastActivityAt ?: 0, message.timestamp)
        pendingMessages.getOrPut(id) { mutableListOf() } += message
        if (!flushScheduled) {
            flushScheduled = true
            scope.launch {
                delay(MESSAGE_FLUSH_MILLIS)
                enqueue {
                    flushScheduled = false
                    flushMessages(null)
                }
            }
        }
    }

    /** Writes queued messages ([only] those records, or all) and their counters. Op loop only. */
    private suspend fun flushMessages(only: Collection<String>?) {
        val ids = only?.filter { it in pendingMessages } ?: pendingMessages.keys.toList()
        for (id in ids) {
            val batch = pendingMessages.remove(id) ?: continue
            val stats = socketStats[id] ?: continue
            if (!insertMessages(id, batch, stats)) continue
            stats.stored += batch.size
            if (stats.stored > MAX_MESSAGES_PER_SOCKET) {
                val messages = database.messages()
                val chars = messages.charsBeyond(id, MAX_MESSAGES_PER_SOCKET)
                val removed = messages.trim(id, MAX_MESSAGES_PER_SOCKET)
                stats.dropped += removed
                stats.stored -= removed
                stats.bytes = (stats.bytes - chars).coerceAtLeast(0)
            }
            database.records().updateMessageStats(id, stats.sent, stats.received, stats.bytes, stats.dropped, stats.lastActivityAt)
        }
    }

    /**
     * Inserts a batch. If the socket's record was cleared meanwhile (the foreign key refuses the
     * rows), the still-open socket is recorded again from now on, in its session; if that session
     * was deleted, the socket is no longer recorded.
     */
    private suspend fun insertMessages(id: String, batch: List<MessageEntity>, stats: SocketStats): Boolean {
        val messages = database.messages()
        try {
            messages.insertAll(batch)
            return true
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
        }
        val snapshot = socketSnapshots[id]
        val sessionId = recordSessions[id]
        if (snapshot == null || sessionId == null || database.sessions().get(sessionId) == null) {
            abandonedSockets += id
            return false
        }
        stats.sent = batch.count { it.type != MessageTypes.CLOSE && it.direction == MessageDirections.SENT }
        stats.received = batch.count { it.type != MessageTypes.CLOSE && it.direction == MessageDirections.RECEIVED }
        stats.bytes = batch.sumOf { (it.payload?.length ?: 0).toLong() }
        stats.dropped = 0
        stats.stored = 0
        database.records().upsert(withDerived(snapshot).copy(sessionId = sessionId))
        return try {
            messages.insertAll(batch)
            true
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            abandonedSockets += id
            false
        }
    }

    /**
     * The handshake of an outer WebSocket record is done: later requests to the same URL are
     * other requests, never inner captures of this one. Details already merged are kept.
     */
    fun handshakeDoneInLoop(recordId: String) {
        val key = outerKeys.remove(recordId) ?: return
        val list = inFlightOuter[key] ?: return
        list.removeAll { it.id == recordId }
        if (list.isEmpty()) inFlightOuter.remove(key)
    }

    // endregion

    // region Nested captures

    // Two capture sources can see the same request (Ktor on an OkHttp client with the Kotlinspect
    // interceptor; Alamofire on a URLSession with the automatic capture). The outer source keeps
    // the record; the inner one becomes a shadow whose extra details are merged into it.

    private class InFlightOuter(val id: String, val source: String, val startedAt: Long) {
        var claimed = false
    }

    // Owned by the op loop.
    private val inFlightOuter = mutableMapOf<String, MutableList<InFlightOuter>>()
    private val outerKeys = mutableMapOf<String, String>()
    private val mergedExtras = mutableMapOf<String, CaptureExtras>()

    private fun trackOuter(record: RecordEntity) {
        if (record.source !in OUTER_SOURCES) return
        val key = nestedCaptureKey(record.method, record.url) ?: return
        inFlightOuter.getOrPut(key) { mutableListOf() } += InFlightOuter(record.id, record.source, record.startedAt)
        outerKeys[record.id] = key
    }

    private fun untrackOuter(recordId: String) {
        val key = outerKeys.remove(recordId) ?: return
        val list = inFlightOuter[key] ?: return
        list.removeAll { it.id == recordId }
        if (list.isEmpty()) inFlightOuter.remove(key)
    }

    /**
     * Pairs an inner capture with the oldest unclaimed in-flight outer record for the same request
     * that started no later than it. Returns that record's id, or null when the inner capture
     * should be stored on its own. Must run on the op loop.
     */
    fun claimOuter(innerSource: String, method: String, url: String, startedAt: Long): String? {
        if (!config.dedupeNestedCaptures) return null
        val outerSource = INNER_TO_OUTER[innerSource] ?: return null
        val key = nestedCaptureKey(method, url) ?: return null
        val outer = inFlightOuter[key]
            ?.filter { !it.claimed && it.source == outerSource && it.startedAt <= startedAt }
            ?.minByOrNull { it.startedAt }
            ?: return null
        outer.claimed = true
        return outer.id
    }

    // An outer source can report a request a moment after the inner one already started it:
    // Alamofire delivers event-monitor callbacks asynchronously, so the automatic URLSession
    // capture may begin first. A late outer record then takes the inner one over.

    private class InFlightInner(val capture: LateShadow, val source: String, val startedAt: Long)

    // Owned by the op loop.
    private val inFlightInner = mutableMapOf<String, MutableList<InFlightInner>>()
    private val innerKeys = mutableMapOf<String, String>()

    /** Registers a stored inner record that a late outer record may take over. Op loop only. */
    fun trackInner(capture: LateShadow, record: RecordEntity) {
        if (!config.dedupeNestedCaptures || record.source !in INNER_TO_OUTER) return
        val key = nestedCaptureKey(record.method, record.url) ?: return
        inFlightInner.getOrPut(key) { mutableListOf() } += InFlightInner(capture, record.source, record.startedAt)
        innerKeys[record.id] = key
    }

    private fun untrackInner(recordId: String) {
        val key = innerKeys.remove(recordId) ?: return
        val list = inFlightInner[key] ?: return
        list.removeAll { it.capture.recordId == recordId }
        if (list.isEmpty()) inFlightInner.remove(key)
    }

    private suspend fun adoptLateInner(outer: RecordEntity) {
        if (!config.dedupeNestedCaptures || outer.source !in LATE_OUTER_SOURCES) return
        val key = outerKeys[outer.id] ?: return
        val list = inFlightInner[key] ?: return
        val inner = list
            .filter { INNER_TO_OUTER[it.source] == outer.source && it.startedAt >= outer.startedAt - LATE_OUTER_MILLIS }
            .minByOrNull { it.startedAt }
            ?: return
        list.remove(inner)
        if (list.isEmpty()) inFlightInner.remove(key)
        innerKeys.remove(inner.capture.recordId)
        inFlightOuter[key]?.firstOrNull { it.id == outer.id }?.claimed = true
        inner.capture.becomeShadowOf(outer.id)
    }

    /** Deletes a record that turned out to be a duplicate. Op loop only. */
    suspend fun dropRecord(recordId: String) {
        forget(recordId)
        database.records().deleteIds(listOf(recordId))
    }

    /**
     * Fills a record's empty fields from [extras] without overwriting anything it already has:
     * a shadow capture's details for its outer record, or timings measured after a record ended.
     * Must run on the op loop.
     */
    suspend fun fillRecord(recordId: String, extras: CaptureExtras) {
        if (recordId in recordSessions) {
            // Still in flight: keep the details so the outer source's later snapshots retain them.
            mergedExtras[recordId] = mergedExtras[recordId]?.fillFrom(extras) ?: extras
        }
        val records = database.records()
        val current = records.get(recordId) ?: return
        records.upsert(current.fillFrom(extras))
    }

    // endregion

    // region Sessions

    private suspend fun initialize() {
        val records = database.records()
        val sessions = database.sessions()
        records.interruptPending("Interrupted: the app stopped before this call finished")
        records.interruptOpenWebSockets("Interrupted: the app stopped while the connection was open")
        sessions.all()
            .filter { effectiveRetention(it) == RetentionPolicy.InMemoryOnly }
            .forEach {
                records.deleteSession(it.id)
                database.logs().deleteSession(it.id)
                sessions.delete(it.id)
            }
        val id = when (val policy = config.sessionPolicy) {
            SessionPolicy.NewPerLaunch -> createSession(newSessionId(), "Launch ${formatTimestamp(clock())}")
            is SessionPolicy.Fixed -> findOrCreateSession(policy.name)
            SessionPolicy.Manual -> sessions.getValue(KEY_ACTIVE_SESSION)?.takeIf { sessions.get(it) != null }
                ?: findOrCreateSession(DEFAULT_SESSION)
        }
        setCurrent(id)
        applyRetention()
    }

    private suspend fun currentOrDefault(): String =
        _currentSessionId.value ?: findOrCreateSession(DEFAULT_SESSION).also { setCurrent(it) }

    suspend fun findOrCreateSession(name: String): String {
        sessionIdsByName[name]?.let { return it }
        val id = database.sessions().byName(name)?.id ?: createSession(newSessionId(), name)
        sessionIdsByName[name] = id
        return id
    }

    private suspend fun createSession(
        id: String,
        name: String,
        tags: Set<String> = emptySet(),
        metadata: Map<String, String> = emptyMap(),
        retention: RetentionPolicy? = null,
    ): String {
        database.sessions().upsert(
            SessionEntity(
                id = id,
                name = name,
                createdAt = clock(),
                tags = Codecs.encodeTags(tags),
                metadata = Codecs.encodeMetadata(metadata),
                retention = retention?.let(Codecs::encodeRetention),
            ),
        )
        sessionIdsByName[name] = id
        return id
    }

    private suspend fun setCurrent(id: String) {
        _currentSessionId.value = id
        database.sessions().putValue(KeyValueEntity(KEY_ACTIVE_SESSION, id))
    }

    /** Creates a session and makes it current. Returns its id immediately. */
    fun startSession(
        name: String?,
        tags: Set<String>,
        metadata: Map<String, String>,
        retention: RetentionPolicy?,
    ): String {
        val id = newSessionId()
        enqueue {
            createSession(id, name ?: "Session ${formatTimestamp(clock())}", tags, metadata, retention)
            setCurrent(id)
        }
        return id
    }

    fun switchSession(id: String) = enqueue {
        if (database.sessions().get(id) != null) setCurrent(id)
    }

    fun clearSession(id: String) = enqueue {
        database.records().deleteSession(id)
        database.logs().deleteSession(id)
    }

    fun deleteSession(id: String) = enqueue {
        database.records().deleteSession(id)
        database.logs().deleteSession(id)
        database.sessions().delete(id)
        sessionIdsByName.entries.removeAll { it.value == id }
        if (_currentSessionId.value == id) {
            val next = database.sessions().all().firstOrNull()?.id ?: createSession(newSessionId(), DEFAULT_SESSION)
            setCurrent(next)
        }
    }

    fun clearAll() = enqueue {
        val current = currentOrDefault()
        database.records().deleteAll()
        database.logs().deleteAll()
        database.sessions().deleteAllExcept(current)
        sessionIdsByName.entries.removeAll { it.value != current }
    }

    fun updateCurrentSession(addTags: Set<String> = emptySet(), putMetadata: Map<String, String> = emptyMap()) = enqueue {
        val id = currentOrDefault()
        val session = database.sessions().get(id) ?: return@enqueue
        database.sessions().upsert(
            session.copy(
                tags = Codecs.encodeTags(Codecs.decodeTags(session.tags) + addTags),
                metadata = Codecs.encodeMetadata(Codecs.decodeMetadata(session.metadata) + putMetadata),
            ),
        )
    }

    // endregion

    // region Retention

    private fun effectiveRetention(session: SessionEntity): RetentionPolicy? =
        Codecs.decodeRetention(session.retention) ?: config.sessionRetention[session.name]

    private fun scheduleRetention() {
        if (retentionJob?.isActive == true) return
        retentionJob = scope.launch {
            delay(retentionDelayMillis)
            enqueue { applyRetention() }
        }
    }

    suspend fun applyRetention() {
        val records = database.records()
        val sessions = database.sessions().all()
        val overrides = sessions.mapNotNull { s -> effectiveRetention(s)?.let { s.id to it } }.toMap()
        val now = clock()
        for ((sessionId, policy) in overrides) {
            when (policy) {
                RetentionPolicy.Forever, RetentionPolicy.InMemoryOnly -> Unit
                is RetentionPolicy.MaxAge -> records.deleteOlderThanScoped(sessionId, now - policy.maxAge.inWholeMilliseconds)
                is RetentionPolicy.MaxCount -> deleteBeyondCount(records.sizesScoped(sessionId), policy.count)
                is RetentionPolicy.MaxSize -> deleteBeyondSize(records.sizesScoped(sessionId), policy.bytes)
            }
        }
        val excluded = overrides.keys.toList()
        when (val policy = config.retention) {
            RetentionPolicy.Forever, RetentionPolicy.InMemoryOnly -> Unit
            is RetentionPolicy.MaxAge -> records.deleteOlderThanGlobal(excluded, now - policy.maxAge.inWholeMilliseconds)
            is RetentionPolicy.MaxCount -> deleteBeyondCount(records.sizesGlobal(excluded), policy.count)
            is RetentionPolicy.MaxSize -> deleteBeyondSize(records.sizesGlobal(excluded), policy.bytes)
        }
        if (config.sessionPolicy == SessionPolicy.NewPerLaunch) {
            _currentSessionId.value?.let { database.sessions().deleteEmptyExcept(it) }
        }
    }

    private suspend fun deleteBeyondCount(newestFirst: List<io.github.asterx5.kotlinspect.internal.db.RecordSize>, count: Int) {
        if (newestFirst.size <= count) return
        deleteIds(newestFirst.drop(count.coerceAtLeast(0)).map { it.id })
    }

    private suspend fun deleteBeyondSize(newestFirst: List<io.github.asterx5.kotlinspect.internal.db.RecordSize>, bytes: Long) {
        var total = 0L
        val doomed = newestFirst.filter { total += it.storedBytes; total > bytes }.map { it.id }
        deleteIds(doomed)
    }

    private suspend fun deleteIds(ids: List<String>) {
        ids.chunked(500).forEach { database.records().deleteIds(it) }
    }

    // endregion

    companion object {
        /** Sources that wrap another capture source keep the record when both see a request. */
        private val INNER_TO_OUTER = mapOf("okhttp" to RecordSources.KTOR, "urlsession" to "alamofire")
        private val OUTER_SOURCES = INNER_TO_OUTER.values.toSet()

        /**
         * Outer sources whose reports can arrive after the inner capture began. Only Alamofire:
         * Ktor always begins before its OkHttp engine runs, so an earlier OkHttp record is a
         * different request.
         */
        private val LATE_OUTER_SOURCES = setOf("alamofire")

        /** How long before a late outer record an inner one may have started and still be its duplicate. */
        private const val LATE_OUTER_MILLIS = 2_000L

        private const val LOG_BATCH_DELAY_MILLIS = 50L

        /** How often queued WebSocket messages are written. */
        const val MESSAGE_FLUSH_MILLIS: Long = 100L

        /** Newest messages kept per WebSocket; older ones are removed and counted. */
        const val MAX_MESSAGES_PER_SOCKET: Int = 1_000

        private const val CALL_PENDING = "Pending"
        private const val MAX_LOG_BATCH = 500
        private const val MAX_LOG_MESSAGE = 32_000
        const val DEFAULT_SESSION: String = "Default"
        private const val KEY_ACTIVE_SESSION = "activeSession"

        fun newSessionId(): String = Uuid.random().toString()
        fun newRecordId(): String = Uuid.random().toString()
    }
}

/** Details an inner capture contributes to the outer record of the same request. */
internal data class CaptureExtras(
    val protocol: String? = null,
    val serverIpAddress: String? = null,
    val operationName: String? = null,
    val timingBlocked: Long? = null,
    val timingDns: Long? = null,
    val timingConnect: Long? = null,
    val timingSsl: Long? = null,
    val timingSend: Long? = null,
    val timingWait: Long? = null,
    val timingReceive: Long? = null,
) {
    /** Keeps this object's values and takes [other]'s only where this one has none. */
    fun fillFrom(other: CaptureExtras): CaptureExtras = CaptureExtras(
        protocol = protocol ?: other.protocol,
        serverIpAddress = serverIpAddress ?: other.serverIpAddress,
        operationName = operationName ?: other.operationName,
        timingBlocked = timingBlocked ?: other.timingBlocked,
        timingDns = timingDns ?: other.timingDns,
        timingConnect = timingConnect ?: other.timingConnect,
        timingSsl = timingSsl ?: other.timingSsl,
        timingSend = timingSend ?: other.timingSend,
        timingWait = timingWait ?: other.timingWait,
        timingReceive = timingReceive ?: other.timingReceive,
    )
}

/** Fills this record's empty fields from [extras]; values already present win. */
internal fun RecordEntity.fillFrom(extras: CaptureExtras): RecordEntity = copy(
    protocol = protocol ?: extras.protocol,
    serverIpAddress = serverIpAddress ?: extras.serverIpAddress,
    operationName = operationName ?: extras.operationName,
    timingBlocked = timingBlocked ?: extras.timingBlocked,
    timingDns = timingDns ?: extras.timingDns,
    timingConnect = timingConnect ?: extras.timingConnect,
    timingSsl = timingSsl ?: extras.timingSsl,
    timingSend = timingSend ?: extras.timingSend,
    timingWait = timingWait ?: extras.timingWait,
    timingReceive = timingReceive ?: extras.timingReceive,
)

/**
 * "GET https://host:443/path?query": the same request as seen by two capture sources maps to the
 * same key whatever each client's URL formatting (default ports, an empty path).
 */
internal fun nestedCaptureKey(method: String, url: String): String? {
    val parsed = runCatching { io.ktor.http.Url(url) }.getOrNull() ?: return null
    val query = parsed.encodedQuery.let { if (it.isEmpty()) "" else "?$it" }
    val path = parsed.encodedPath.ifEmpty { "/" }
    // A WebSocket handshake is an HTTP request: Ktor reports ws://, OkHttp http://.
    val scheme = when (parsed.protocol.name) {
        "ws" -> "http"
        "wss" -> "https"
        else -> parsed.protocol.name
    }
    return "${method.uppercase()} $scheme://${parsed.host.lowercase()}:${parsed.port}$path$query"
}

/** An inner capture that can turn into a shadow after it was stored (see adoptLateInner). */
internal interface LateShadow {
    val recordId: String

    /** Removes its own record and from now on only adds details to [outerId]. Op loop only. */
    suspend fun becomeShadowOf(outerId: String)
}
