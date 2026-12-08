package io.github.asterx5.kotlinspect.internal.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One captured event. The generic columns describe any [source] ("ktor", "okhttp", "urlsession",
 * "alamofire" or a custom id); the HTTP columns are null for other kinds of records.
 *
 * Timings: Ktor records derive them from timestamps, following HAR: send = requestSentAt -
 * startedAt, wait = responseStartedAt - requestSentAt, receive = completedAt - responseStartedAt.
 * Sources that measure phases themselves fill the `timing*` columns (milliseconds), which take
 * precedence when present.
 */
@Entity(
    tableName = "records",
    indices = [Index("sessionId"), Index("startedAt"), Index("endpointKey")],
)
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public data class RecordEntity(
    @PrimaryKey public val id: String,
    public val sessionId: String,
    public val source: String,
    public val kind: String,
    public val state: String,
    public val startedAt: Long,
    public val requestSentAt: Long? = null,
    public val responseStartedAt: Long? = null,
    public val completedAt: Long? = null,
    public val durationMs: Long? = null,
    public val endpointKey: String? = null,
    public val fingerprint: String? = null,
    public val error: String? = null,
    // HTTP
    public val method: String = "",
    public val url: String = "",
    public val scheme: String = "",
    public val host: String = "",
    public val path: String = "",
    public val requestHeaders: String = "[]",
    public val requestContentType: String? = null,
    public val requestBody: String? = null,
    public val requestBodySize: Long? = null,
    public val requestBodyTruncated: Boolean = false,
    public val requestBodyNote: String? = null,
    public val statusCode: Int? = null,
    public val statusText: String? = null,
    public val protocol: String? = null,
    public val responseHeaders: String = "[]",
    public val responseContentType: String? = null,
    public val responseBody: String? = null,
    public val responseBodySize: Long? = null,
    public val responseBodyTruncated: Boolean = false,
    public val responseBodyNote: String? = null,
    /** Bytes of body text stored for this record, used by size-based retention. */
    public val storedBytes: Long = 0,
    /** A human title for the call, such as an API method name. Added in database version 3. */
    public val operationName: String? = null,
    public val serverIpAddress: String? = null,
    public val timingBlocked: Long? = null,
    public val timingDns: Long? = null,
    public val timingConnect: Long? = null,
    /** TLS handshake, which is part of [timingConnect]. */
    public val timingSsl: Long? = null,
    public val timingSend: Long? = null,
    public val timingWait: Long? = null,
    public val timingReceive: Long? = null,
    // Added in database version 4.
    /** The last message or state change of a WebSocket; lists sort by it so busy sockets rise. */
    public val lastActivityAt: Long? = null,
    @ColumnInfo(defaultValue = "0") public val messagesSent: Int = 0,
    @ColumnInfo(defaultValue = "0") public val messagesReceived: Int = 0,
    /** Characters of message text stored for this WebSocket, used by size-based retention. */
    @ColumnInfo(defaultValue = "0") public val messageBytes: Long = 0,
    /** Oldest messages removed to keep a WebSocket within its message limit. */
    @ColumnInfo(defaultValue = "0") public val messagesDropped: Int = 0,
    public val closeCode: Int? = null,
    public val closeReason: String? = null,
    /** "query", "mutation" or "subscription" when the request is a GraphQL operation. */
    public val graphqlType: String? = null,
    /** Number of entries in a GraphQL response's "errors" array, when it has any. */
    public val graphqlErrors: Int? = null,
)

/**
 * One WebSocket message (or close frame), in the order it was sent or received. Removed with its
 * record by the foreign key.
 */
@Entity(
    tableName = "ws_messages",
    indices = [Index("recordId")],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = RecordEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordId"],
            onDelete = androidx.room.ForeignKey.CASCADE,
        ),
    ],
)
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public data class MessageEntity(
    @PrimaryKey(autoGenerate = true) public val id: Long = 0,
    public val recordId: String,
    public val timestamp: Long,
    /** [MessageDirections.SENT] or [MessageDirections.RECEIVED]. */
    public val direction: String,
    /** [MessageTypes.TEXT], [MessageTypes.BINARY] or [MessageTypes.CLOSE]. */
    public val type: String,
    /** Text messages: the (possibly truncated, redacted) text; close frames: the reason. */
    public val payload: String?,
    /** Size in bytes as sent or received. */
    public val size: Long,
    public val truncated: Boolean = false,
    public val closeCode: Int? = null,
)

@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public object MessageDirections {
    public const val SENT: String = "sent"
    public const val RECEIVED: String = "received"
}

@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public object MessageTypes {
    public const val TEXT: String = "text"
    public const val BINARY: String = "binary"
    public const val CLOSE: String = "close"
}

/** A message row for lists: the payload cut to a preview, so long messages stay out of memory. */
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public data class MessageSummary(
    public val id: Long,
    public val recordId: String,
    public val timestamp: Long,
    public val direction: String,
    public val type: String,
    public val preview: String?,
    public val size: Long,
    public val truncated: Boolean,
    public val closeCode: Int?,
)

@Entity(tableName = "sessions", indices = [Index("name")])
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public data class SessionEntity(
    @PrimaryKey public val id: String,
    public val name: String,
    public val createdAt: Long,
    /** JSON array of strings. */
    public val tags: String = "[]",
    /** JSON object of string values. */
    public val metadata: String = "{}",
    /** Encoded [io.github.asterx5.kotlinspect.RetentionPolicy] override, or null for the global one. */
    public val retention: String? = null,
)

@Entity(tableName = "kv")
internal data class KeyValueEntity(
    @PrimaryKey val key: String,
    val value: String,
)

internal data class RecordSize(
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "storedBytes") val storedBytes: Long,
)

/** The columns the call list needs: everything except headers and bodies. */
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public data class RecordSummary(
    public val id: String,
    public val sessionId: String,
    public val state: String,
    public val startedAt: Long,
    public val durationMs: Long?,
    public val method: String,
    public val url: String,
    public val host: String,
    public val path: String,
    public val statusCode: Int?,
    public val requestBodySize: Long?,
    public val responseBodySize: Long?,
    public val error: String?,
    public val source: String = "ktor",
    public val operationName: String? = null,
    public val kind: String = "http.call",
    public val lastActivityAt: Long? = null,
    public val messagesSent: Int = 0,
    public val messagesReceived: Int = 0,
    public val closeCode: Int? = null,
    public val graphqlType: String? = null,
    public val graphqlErrors: Int? = null,
)

/** Aggregates for one session, computed in a single query. */
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public data class CallCounts(
    public val total: Int = 0,
    public val inFlight: Int = 0,
    public val errors: Int = 0,
    public val bytes: Long = 0,
    public val avgMs: Long? = null,
)

@io.github.asterx5.kotlinspect.InternalKotlinspectApi
public data class SessionCount(
    @ColumnInfo(name = "sessionId") public val sessionId: String,
    @ColumnInfo(name = "calls") public val calls: Int,
)

/** One Kotlog entry, stored in the session that was current when it was logged. */
@io.github.asterx5.kotlinspect.InternalKotlinspectApi
@Entity(tableName = "logs", indices = [Index("sessionId"), Index("timestamp")])
public data class LogEntity(
    @PrimaryKey(autoGenerate = true) public val id: Long = 0,
    public val sessionId: String,
    public val timestamp: Long,
    /** A [io.github.asterx5.kotlog.LogLevel] name. */
    public val level: String,
    public val tag: String,
    public val layer: String?,
    public val message: String,
    public val throwable: String?,
)
