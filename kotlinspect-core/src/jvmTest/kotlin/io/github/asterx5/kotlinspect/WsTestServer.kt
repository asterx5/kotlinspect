package io.github.asterx5.kotlinspect

import io.github.asterx5.kotlinspect.internal.KotlinspectRuntime
import io.github.asterx5.kotlinspect.internal.db.MessageEntity
import io.github.asterx5.kotlinspect.internal.db.RecordEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A local WebSocket server for tests. Each [socket] call accepts one connection, which says
 * "hello" when it opens and then answers:
 * - "close-me": closes with 4000 "bye";
 * - "burst:N": sends "m1" … "mN";
 * - "big:N": sends a text of N characters;
 * - "silent": nothing;
 * - any other text: "echo:<text>"; binary: the same bytes back.
 * It completes the closing handshake the client starts.
 */
internal class WsTestServer : AutoCloseable {
    private val server = MockWebServer()

    /** What the server received, in order: "text:…", "binary:<size>", "close:<code>". */
    val received: MutableList<String> = CopyOnWriteArrayList()

    init {
        server.start()
    }

    fun socket(greeting: String? = "hello"): WsTestServer {
        server.enqueue(MockResponse().withWebSocketUpgrade(Script(greeting)))
        return this
    }

    /** The next handshake is refused with [code]. */
    fun refuse(code: Int = 403): WsTestServer {
        server.enqueue(MockResponse().setResponseCode(code).setBody("refused"))
        return this
    }

    fun wsUrl(path: String = "/socket"): String = "ws://127.0.0.1:${server.port}$path"

    fun httpUrl(path: String = "/socket"): String = "http://127.0.0.1:${server.port}$path"

    override fun close() {
        runCatching { server.shutdown() }
    }

    private inner class Script(private val greeting: String?) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            greeting?.let { webSocket.send(it) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            received += "text:$text"
            when {
                text == "close-me" -> webSocket.close(4000, "bye")
                text.startsWith("burst:") -> repeat(text.removePrefix("burst:").toInt()) { webSocket.send("m${it + 1}") }
                text.startsWith("big:") -> webSocket.send("x".repeat(text.removePrefix("big:").toInt()))
                text == "silent" -> Unit
                else -> webSocket.send("echo:$text")
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            received += "binary:${bytes.size}"
            webSocket.send(bytes)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            received += "close:$code"
            webSocket.close(code, reason)
        }
    }
}

/** Waits in real time until [check] holds, failing after five seconds. */
internal suspend fun eventually(what: String = "condition", check: suspend () -> Boolean) = withContext(Dispatchers.Default) {
    try {
        withTimeout(5_000) {
            while (!check()) delay(20)
        }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("Timed out waiting for $what")
    }
}

/** The only WebSocket record of the current session, once it has ended. */
internal suspend fun KotlinspectRuntime.endedSocket(): RecordEntity {
    var socket: RecordEntity? = null
    eventually("the WebSocket record to end") {
        socket = allRecords().singleOrNull { it.kind == "websocket" && it.state != CallState.Pending.name }
        socket != null
    }
    return socket!!
}

/** A record's messages, oldest first. */
internal suspend fun KotlinspectRuntime.messagesOf(recordId: String): List<MessageEntity> {
    awaitIdle()
    return database.messages().forRecord(recordId)
}

/** "S text:ping", "R binary:3", "S close:1000" — a message as one comparable line. */
internal fun MessageEntity.line(): String {
    val dir = if (direction == "sent") "S" else "R"
    return when (type) {
        "text" -> "$dir text:$payload"
        "binary" -> "$dir binary:$size"
        else -> "$dir close:$closeCode" + (payload?.let { ":$it" } ?: "")
    }
}
