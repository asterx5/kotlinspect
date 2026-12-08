package io.github.asterx5.kotlinspect

import io.github.asterx5.kotlinspect.internal.KotlinspectRuntime
import io.github.asterx5.kotlinspect.internal.ResolvedConfig
import io.github.asterx5.kotlinspect.okhttp.kotlinspect
import io.github.asterx5.kotlinspect.okhttp.kotlinspectWebSockets
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.cio.CIO
import io.ktor.client.engine.java.Java
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.cio.webSocketRaw
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Ktor WebSockets through the plugin, against a real local server, on every JVM engine with its
 * own WebSocket implementation (OkHttp, CIO, Java). Each scenario also runs without Kotlinspect:
 * the app must see exactly the same frames and outcome either way.
 */
class KtorWebSocketTest {
    private val servers = mutableListOf<WsTestServer>()
    private val clients = mutableListOf<HttpClient>()

    @AfterTest
    fun tearDown() {
        clients.forEach { runCatching { it.close() } }
        servers.forEach { it.close() }
        Kotlinspect.installRuntime(null)
    }

    private fun server(): WsTestServer = WsTestServer().also { servers += it }

    private fun runtime(configure: KotlinspectConfigBuilder.() -> Unit = {}): KotlinspectRuntime {
        val config = ResolvedConfig.from(KotlinspectConfigBuilder().apply(configure))
        return KotlinspectRuntime(config, databaseFactory = { inMemoryDatabase() }, clock = System::currentTimeMillis).also { it.start() }
    }

    private val engines: List<Pair<String, HttpClientEngineFactory<HttpClientEngineConfig>>> = listOf(
        "OkHttp" to OkHttp,
        "CIO" to CIO,
        "Java" to Java,
    )

    /** A client with the WebSockets plugin, and Kotlinspect recording into [runtime] when given. */
    private fun client(engine: HttpClientEngineFactory<HttpClientEngineConfig>, runtime: KotlinspectRuntime?, kotlinspectFirst: Boolean = false): HttpClient =
        HttpClient(engine) {
            if (kotlinspectFirst && runtime != null) install(KotlinspectPlugin) { runtimeProvider = { runtime } }
            install(WebSockets)
            if (!kotlinspectFirst && runtime != null) install(KotlinspectPlugin) { runtimeProvider = { runtime } }
        }.also { clients += it }

    private fun forEachEngine(block: suspend (name: String, engine: HttpClientEngineFactory<HttpClientEngineConfig>) -> Unit) = runBlocking {
        for ((name, engine) in engines) {
            try {
                withTimeout(20_000) { block(name, engine) }
            } catch (e: Throwable) {
                throw AssertionError("[$name] ${e.message}", e)
            }
        }
    }

    // region Conversation: the block form, closed by the app

    private suspend fun conversation(client: HttpClient, url: String): List<String> {
        val seen = mutableListOf<String>()
        client.webSocket(url) {
            seen += (incoming.receive() as Frame.Text).readText()
            send("ping")
            seen += (incoming.receive() as Frame.Text).readText()
            outgoing.send(Frame.Binary(true, byteArrayOf(1, 2, 3)))
            seen += "binary:" + (incoming.receive() as Frame.Binary).data.size
            send(Frame.Text("""{"type":"subscribe","id":1}"""))
            seen += (incoming.receiveCatching().getOrNull() as Frame.Text).readText()
        }
        return seen
    }

    @Test
    fun conversationIsRecordedAndUnchanged() = forEachEngine { name, engine ->
        val expected = listOf("hello", "echo:ping", "binary:3", """echo:{"type":"subscribe","id":1}""")

        val plain = server().socket()
        assertEquals(expected, conversation(client(engine, null), plain.wsUrl()), "without Kotlinspect")

        val rt = runtime()
        val s = server().socket()
        assertEquals(expected, conversation(client(engine, rt, kotlinspectFirst = name == "CIO"), s.wsUrl("/chat?room=1")), "with Kotlinspect")

        val socket = rt.endedSocket()
        assertEquals("websocket", socket.kind)
        assertEquals("ktor", socket.source)
        assertEquals("GET", socket.method)
        assertEquals(s.wsUrl("/chat?room=1"), socket.url)
        assertEquals(101, socket.statusCode)
        assertEquals(CallState.Complete.name, socket.state)
        assertEquals(1000, socket.closeCode)
        assertEquals(3, socket.messagesSent)
        assertEquals(4, socket.messagesReceived)
        assertNotNull(socket.lastActivityAt)
        assertNotNull(socket.durationMs)
        val lines = rt.messagesOf(socket.id).map { it.line() }
        assertEquals(
            listOf(
                "R text:hello",
                "S text:ping",
                "R text:echo:ping",
                "S binary:3",
                "R binary:3",
                """S text:{"type":"subscribe","id":1}""",
                """R text:echo:{"type":"subscribe","id":1}""",
                "S close:1000",
            ),
            lines,
        )
        eventually("[$name] the server to see the close") { s.received.contains("close:1000") }
        assertEquals(listOf("text:ping", "binary:3", """text:{"type":"subscribe","id":1}""", "close:1000"), s.received)
        // Only the socket: no stray HTTP record for the handshake.
        assertEquals(1, rt.allRecords().size)
    }

    // endregion

    // region The server closes

    @Test
    fun serverCloseIsRecordedWithItsCodeAndReason() = forEachEngine { _, engine ->
        suspend fun run(client: HttpClient, url: String): String {
            var end = ""
            client.webSocket(url) {
                incoming.receive()
                send("close-me")
                val next = incoming.receiveCatching()
                end = if (next.isClosed) "closed" else "frame"
            }
            return end
        }
        assertEquals("closed", run(client(engine, null), server().socket().wsUrl()))

        val rt = runtime()
        assertEquals("closed", run(client(engine, rt), server().socket().wsUrl()))
        val socket = rt.endedSocket()
        assertEquals(CallState.Complete.name, socket.state)
        assertEquals(4000, socket.closeCode)
        assertEquals("bye", socket.closeReason)
        assertEquals(listOf("R text:hello", "S text:close-me"), rt.messagesOf(socket.id).map { it.line() }.filter { !it.contains("close:") })
    }

    // endregion

    // region The session form, iterated

    @Test
    fun sessionFormWithIterationAndFlows() = forEachEngine { _, engine ->
        suspend fun run(client: HttpClient, url: String): List<String> {
            val session = client.webSocketSession(url)
            val got = mutableListOf<String>()
            session.send("burst:5")
            for (frame in session.incoming) {
                got += (frame as Frame.Text).readText()
                if (got.size == 6) break
            }
            session.send("burst:3")
            got += session.incoming.receiveAsFlow().take(3).toList().map { (it as Frame.Text).readText() }
            session.close(CloseReason(CloseReason.Codes.GOING_AWAY, "done"))
            return got
        }
        val expected = listOf("hello", "m1", "m2", "m3", "m4", "m5", "m1", "m2", "m3")
        assertEquals(expected, run(client(engine, null), server().socket().wsUrl()))

        val rt = runtime()
        assertEquals(expected, run(client(engine, rt), server().socket().wsUrl()))
        val socket = rt.endedSocket()
        assertEquals(CallState.Complete.name, socket.state)
        assertEquals(9, socket.messagesReceived)
        assertEquals(2, socket.messagesSent)
        val lines = rt.messagesOf(socket.id).map { it.line() }
        assertEquals("S close:1001:done", lines.last())
        // Ktor messages are recorded as the app takes them: it sent before reading the greeting.
        assertEquals(listOf("S text:burst:5", "R text:hello", "R text:m1"), lines.take(3))
    }

    // endregion

    // region Refused handshake and cancellation

    @Test
    fun refusedHandshakeFailsTheSameWayAndIsRecorded() = forEachEngine { name, engine ->
        suspend fun run(client: HttpClient, url: String): String = try {
            client.webSocket(url) { fail("[$name] the handshake should have been refused") }
            "no error"
        } catch (e: Throwable) {
            e::class.qualifiedName.orEmpty()
        }
        val withoutKotlinspect = run(client(engine, null), server().refuse().wsUrl())
        val rt = runtime()
        val withKotlinspect = run(client(engine, rt), server().refuse().wsUrl())
        assertEquals(withoutKotlinspect, withKotlinspect, "the app gets the same error")

        val socket = rt.endedSocket()
        assertTrue(socket.state == CallState.Failed.name || (socket.statusCode ?: 0) == 403, "[$name] recorded as refused: ${socket.state} ${socket.statusCode} ${socket.error}")
        assertTrue(rt.messagesOf(socket.id).isEmpty())
    }

    @Test
    fun cancellingTheAppScopeEndsTheRecord() = forEachEngine { name, engine ->
        val rt = runtime()
        val client = client(engine, rt)
        val s = server().socket()
        coroutineScope {
            val job = launch {
                client.webSocket(s.wsUrl()) {
                    incoming.receive()
                    awaitCancellation()
                }
            }
            eventually("[$name] the greeting to be recorded") { rt.allRecords().singleOrNull()?.messagesReceived == 1 }
            job.cancelAndJoin()
        }
        val socket = rt.endedSocket()
        assertTrue(socket.state != CallState.Pending.name)
        assertNotNull(socket.completedAt)
    }

    // endregion

    // region Living with other calls and other sources

    @Test
    fun httpCallsOnTheSameClientAreUntouched() = forEachEngine { _, engine ->
        val rt = runtime()
        val client = client(engine, rt)
        val s = server()
        s.socket()
        client.webSocket(s.wsUrl()) { incoming.receive() }
        rt.endedSocket()
        // A plain call to another server is still an HTTP record, with its body.
        val http = okhttp3.mockwebserver.MockWebServer().apply {
            enqueue(okhttp3.mockwebserver.MockResponse().setBody("""{"ok":true}""").setHeader("Content-Type", "application/json"))
            start()
        }
        try {
            assertEquals("""{"ok":true}""", client.get(http.url("/plain").toString()).bodyAsText())
            eventually("the HTTP call to finish") { rt.allRecords().any { it.kind == "http.call" && it.state == CallState.Complete.name } }
            val call = rt.allRecords().single { it.kind == "http.call" }
            assertEquals("""{"ok":true}""", call.responseBody)
            assertEquals(0, call.messagesSent)
            assertNull(call.lastActivityAt)
        } finally {
            runCatching { http.shutdown() }
        }
    }

    @Test
    fun ktorOnAnOkHttpClientWithTheInterceptorMakesOneRecord() = runBlocking {
        val rt = runtime()
        Kotlinspect.installRuntime(rt)
        val okHttp = OkHttpClient.Builder().kotlinspect().build()
        val client = HttpClient(OkHttp) {
            engine { preconfigured = okHttp }
            install(WebSockets)
            install(KotlinspectPlugin) { runtimeProvider = { rt } }
        }.also { clients += it }
        val s = server().socket()
        client.webSocket(s.wsUrl()) {
            incoming.receive()
            send("ping")
            incoming.receive()
        }
        val socket = rt.endedSocket()
        delay(200)
        val all = rt.allRecords()
        assertEquals(listOf("websocket"), all.map { it.kind }, "the interceptor's view of the handshake merged into the socket")
        assertEquals("ktor", socket.source)
        assertEquals(listOf("R text:hello", "S text:ping", "R text:echo:ping", "S close:1000"), rt.messagesOf(socket.id).map { it.line() })
    }

    @Test
    fun ktorOnOkHttpWithTheKotlinspectWebSocketFactoryMakesOneRecord() = runBlocking {
        val rt = runtime()
        Kotlinspect.installRuntime(rt)
        val okHttp = OkHttpClient()
        val client = HttpClient(OkHttp) {
            engine {
                preconfigured = okHttp
                webSocketFactory = okHttp.kotlinspectWebSockets()
            }
            install(WebSockets)
            install(KotlinspectPlugin) { runtimeProvider = { rt } }
        }.also { clients += it }
        val s = server().socket()
        client.webSocket(s.wsUrl()) {
            incoming.receive()
            send("ping")
            incoming.receive()
        }
        val socket = rt.endedSocket()
        delay(200)
        assertEquals(listOf("ktor"), rt.allRecords().map { it.source }, "the factory's capture is a shadow of Ktor's")
        assertEquals(listOf("R text:hello", "S text:ping", "R text:echo:ping", "S close:1000"), rt.messagesOf(socket.id).map { it.line() })
    }

    @Test
    fun rawSessionsAreListedAndEnd() = runBlocking {
        val rt = runtime()
        val client = client(CIO, rt)
        val s = server().socket()
        var greeting = ""
        withTimeout(10_000) {
            client.webSocketRaw(request = { url(s.wsUrl()) }) {
                greeting = (incoming.receive() as Frame.Text).readText()
                outgoing.send(Frame.Close(CloseReason(CloseReason.Codes.NORMAL, "")))
                incoming.receiveCatching()
            }
        }
        assertEquals("hello", greeting)
        val socket = rt.endedSocket()
        assertEquals(101, socket.statusCode)
        assertTrue(socket.state == CallState.Complete.name || socket.state == CallState.Cancelled.name, socket.state)
    }

    @Test
    fun disabledPluginLeavesSocketsAlone() = runBlocking {
        val rt = runtime { enabled = false }
        val client = HttpClient(OkHttp) {
            install(WebSockets)
            install(KotlinspectPlugin) { runtimeProvider = { rt } }
        }.also { clients += it }
        val s = server().socket()
        var greeting = ""
        client.webSocket(s.wsUrl()) {
            greeting = (incoming.receive() as Frame.Text).readText()
            assertTrue(this::class.simpleName == "DefaultClientWebSocketSession")
            assertTrue(incoming::class.simpleName != "RecordingReceiveChannel", "not wrapped")
        }
        assertEquals("hello", greeting)
        assertTrue(rt.allRecords().isEmpty())
    }

    // endregion
}
