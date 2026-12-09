package io.github.asterx5.kotlinspect

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.asterx5.kotlinspect.internal.KotlinspectRuntime
import io.github.asterx5.kotlinspect.internal.ResolvedConfig
import io.github.asterx5.kotlinspect.internal.db.KotlinspectDatabase
import io.github.asterx5.kotlinspect.internal.db.RecordEntity
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.util.date.getTimeMillis
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Ktor's Darwin engine (NSURLSessionWebSocketTask) through the plugin, on the iOS simulator. It
 * needs the echo server CI starts on the host (.github/scripts/ws-echo-server.py on port 8765).
 */
class DarwinWebSocketTest {
    private val url = "ws://127.0.0.1:8765/darwin"

    private fun runtime(): KotlinspectRuntime {
        val database = Room.inMemoryDatabaseBuilder<KotlinspectDatabase>()
            .setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()
        val config = ResolvedConfig.from(KotlinspectConfigBuilder())
        return KotlinspectRuntime(config, databaseFactory = { database }, clock = ::getTimeMillis).also { it.start() }
    }

    private suspend fun KotlinspectRuntime.endedSocket(): RecordEntity {
        var found: RecordEntity? = null
        withTimeout(10_000) {
            while (found == null) {
                awaitIdle()
                val session = currentSessionId.value
                found = session?.let { id -> database.records().forSession(id).singleOrNull { it.kind == "websocket" && it.state != "Pending" } }
                if (found == null) delay(50)
            }
        }
        return found!!
    }

    private fun client(rt: KotlinspectRuntime?) = HttpClient(Darwin) {
        install(WebSockets)
        if (rt != null) install(KotlinspectPlugin) { runtimeProvider = { rt } }
    }

    private suspend fun conversation(client: HttpClient): List<String> {
        val seen = mutableListOf<String>()
        client.webSocket(url) {
            seen += (incoming.receive() as Frame.Text).readText()
            send("ping")
            seen += (incoming.receive() as Frame.Text).readText()
            outgoing.send(Frame.Binary(true, byteArrayOf(1, 2, 3)))
            seen += "binary:" + (incoming.receive() as Frame.Binary).data.size
        }
        return seen
    }

    @Test
    fun conversationIsRecordedAndUnchanged() = runBlocking {
        withTimeout(30_000) {
            val expected = listOf("hello", "echo:ping", "binary:3")
            assertEquals(expected, conversation(client(null)), "without Kotlinspect (is the echo server running?)")
            val rt = runtime()
            assertEquals(expected, conversation(client(rt)), "with Kotlinspect")
            val socket = rt.endedSocket()
            assertEquals(101, socket.statusCode)
            assertEquals("Complete", socket.state)
            assertEquals(2, socket.messagesSent)
            assertEquals(3, socket.messagesReceived)
            assertNotNull(socket.lastActivityAt)
            rt.awaitIdle()
            val lines = rt.database.messages().forRecord(socket.id).map { "${it.direction}:${it.type}:${it.payload ?: it.size}" }
            assertEquals(
                listOf("received:text:hello", "sent:text:ping", "received:text:echo:ping", "sent:binary:3", "received:binary:3"),
                lines.filter { !it.contains(":close:") },
            )
        }
    }

    /**
     * The record shows the close the app sees. Usually that is the server's (4000), but Ktor's
     * Darwin engine can fail the pending receive before iOS reports the server's close frame
     * (KTOR-6198); Ktor then closes with a code of its own, and so does the app's closeReason.
     */
    @Test
    fun serverCloseIsRecorded() = runBlocking {
        withTimeout(30_000) {
            val rt = runtime()
            var seenByApp: Int? = null
            client(rt).webSocket(url) {
                incoming.receive()
                send("close-me")
                incoming.receiveCatching()
                seenByApp = withTimeoutOrNull(5_000) { runCatching { closeReason.await() }.getOrNull() }?.code?.toInt()
            }
            val socket = rt.endedSocket()
            assertEquals(seenByApp, socket.closeCode, "the record has the app's close code (state ${socket.state})")
            if (seenByApp == 4000) assertEquals("bye", socket.closeReason)
        }
    }
}
