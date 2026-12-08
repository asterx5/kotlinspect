package io.github.asterx5.kotlinspect

import io.github.asterx5.kotlinspect.internal.KotlinspectRuntime
import io.github.asterx5.kotlinspect.internal.ResolvedConfig
import io.github.asterx5.kotlinspect.okhttp.KotlinspectWebSocketFactory
import io.github.asterx5.kotlinspect.okhttp.kotlinspect
import io.github.asterx5.kotlinspect.okhttp.kotlinspectSession
import io.github.asterx5.kotlinspect.okhttp.kotlinspectWebSockets
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * OkHttp WebSockets through [KotlinspectWebSocketFactory], against a real local server. Runs
 * against each supported OkHttp line with -PokhttpTestVersion (4.9.3, 4.12.1, 5.x).
 */
class OkHttpWebSocketTest {
    private val servers = mutableListOf<WsTestServer>()

    @AfterTest
    fun tearDown() {
        servers.forEach { it.close() }
        Kotlinspect.installRuntime(null)
    }

    private fun server(): WsTestServer = WsTestServer().also { servers += it }

    private fun runtime(configure: KotlinspectConfigBuilder.() -> Unit = {}): KotlinspectRuntime {
        val config = ResolvedConfig.from(KotlinspectConfigBuilder().apply(configure))
        return KotlinspectRuntime(config, databaseFactory = { inMemoryDatabase() }, clock = System::currentTimeMillis)
            .also { it.start() }
            .also { Kotlinspect.installRuntime(it) }
    }

    /** The app's listener: notes what it sees and which socket object it was given. */
    private class AppListener(private val script: (WebSocket, String) -> Unit = { _, _ -> }) : WebSocketListener() {
        val events: MutableList<String> = CopyOnWriteArrayList()
        val sockets: MutableList<WebSocket> = CopyOnWriteArrayList()
        val done = CountDownLatch(1)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            events += "open:${response.code}"
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            sockets += webSocket
            events += "text:$text"
            script(webSocket, text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            sockets += webSocket
            events += "binary:${bytes.size}"
            webSocket.close(1000, "thanks")
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            events += "closing:$code"
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            events += "closed:$code"
            done.countDown()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            events += "failure:${response?.code}"
            done.countDown()
        }
    }

    private fun conversation(factory: WebSocket.Factory, url: String): Pair<WebSocket, AppListener> {
        val listener = AppListener { ws, text ->
            when (text) {
                "hello" -> ws.send("ping")
                "echo:ping" -> ws.send(byteArrayOf(9, 8, 7, 6).toByteString())
            }
        }
        val ws = factory.newWebSocket(Request.Builder().url(url).header("X-App", "1").build(), listener)
        assertTrue(listener.done.await(5, TimeUnit.SECONDS), "the socket closed")
        return ws to listener
    }

    @Test
    fun conversationIsRecordedAndTheAppSeesTheSame() = runBlocking {
        val client = OkHttpClient()
        val (_, plain) = conversation(client, server().socket().wsUrl())

        val rt = runtime()
        val s = server().socket()
        val (ws, recorded) = conversation(client.kotlinspectWebSockets(), s.wsUrl("/live"))
        assertEquals(plain.events, recorded.events, "the app's listener sees the same events")
        assertEquals(listOf("open:101", "text:hello", "text:echo:ping", "binary:4", "closing:1000", "closed:1000"), recorded.events)
        // Every callback got the socket the factory returned.
        assertTrue(recorded.sockets.all { it === ws })

        val socket = rt.endedSocket()
        assertEquals("okhttp", socket.source)
        assertEquals(s.wsUrl("/live"), socket.url)
        assertEquals(101, socket.statusCode)
        assertEquals(CallState.Complete.name, socket.state)
        assertEquals(1000, socket.closeCode)
        assertEquals(2, socket.messagesSent)
        assertEquals(3, socket.messagesReceived)
        assertEquals(
            listOf("R text:hello", "S text:ping", "R text:echo:ping", "S binary:4", "R binary:4", "S close:1000:thanks", "R close:1000:thanks"),
            rt.messagesOf(socket.id).map { it.line() },
        )
        assertTrue(socket.requestHeaders.contains("X-App"))
        assertEquals(1, rt.allRecords().size)
    }

    @Test
    fun withTheInterceptorTooTheSocketIsRecordedOnce() = runBlocking {
        val rt = runtime()
        val client = OkHttpClient.Builder().kotlinspect().build()
        conversation(client.kotlinspectWebSockets(), server().socket().wsUrl())
        rt.endedSocket()
        kotlinx.coroutines.delay(200)
        assertEquals(listOf("websocket"), rt.allRecords().map { it.kind })
    }

    @Test
    fun theInterceptorAloneStillLetsPlainSocketsWork() = runBlocking {
        val rt = runtime()
        val client = OkHttpClient.Builder().kotlinspect().build()
        val (_, listener) = conversation(client, server().socket().wsUrl())
        assertEquals(listOf("open:101", "text:hello", "text:echo:ping", "binary:4", "closing:1000", "closed:1000"), listener.events)
        // Without the factory only the handshake is known, as an ordinary call.
        eventually("the handshake record") { rt.allRecords().any { it.statusCode == 101 && it.state == CallState.Complete.name } }
        assertEquals("http.call", rt.allRecords().single().kind)
    }

    @Test
    fun serverCloseAndRefusedHandshake() = runBlocking {
        val rt = runtime()
        val sockets = OkHttpClient().kotlinspectWebSockets()

        val closing = AppListener { ws, text -> if (text == "hello") ws.send("close-me") }
        sockets.newWebSocket(Request.Builder().url(server().socket().wsUrl()).build(), closing)
        eventually("the server's close") { closing.events.contains("closing:4000") }
        // The app answers the close, as OkHttp apps do.
        closing.sockets.first().close(4000, null)
        assertTrue(closing.done.await(5, TimeUnit.SECONDS))
        val closed = rt.endedSocket()
        assertEquals(4000, closed.closeCode)
        assertEquals("bye", closed.closeReason)
        assertTrue(rt.messagesOf(closed.id).map { it.line() }.contains("R close:4000:bye"))

        rt.clearAll()
        val refused = AppListener()
        sockets.newWebSocket(Request.Builder().url(server().refuse(401).wsUrl()).build(), refused)
        assertTrue(refused.done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("failure:401"), refused.events)
        val failed = rt.endedSocket()
        assertEquals(CallState.Failed.name, failed.state)
        assertEquals(401, failed.statusCode)
    }

    @Test
    fun cancelIsRecordedAsCancelled() = runBlocking {
        val rt = runtime()
        val listener = AppListener()
        val ws = OkHttpClient().kotlinspectWebSockets().newWebSocket(Request.Builder().url(server().socket("hello").wsUrl()).build(), listener)
        eventually("the greeting") { listener.events.contains("text:hello") }
        ws.cancel()
        assertTrue(listener.done.await(5, TimeUnit.SECONDS))
        assertEquals(CallState.Cancelled.name, rt.endedSocket().state)
    }

    @Test
    fun requestSessionTagWins() = runBlocking {
        val rt = runtime()
        val listener = AppListener { ws, text -> if (text == "hello") ws.close(1000, null) }
        OkHttpClient().kotlinspectWebSockets(sessionId = "factory-session")
            .newWebSocket(Request.Builder().url(server().socket().wsUrl()).kotlinspectSession("tagged").build(), listener)
        assertTrue(listener.done.await(5, TimeUnit.SECONDS))
        eventually("the record") { rt.allRecords().any { it.kind == "websocket" && it.state != CallState.Pending.name } }
        val session = rt.database.sessions().byName("tagged")
        assertEquals(session?.id, rt.allRecords().single().sessionId)
    }

    @Test
    fun disabledReturnsOkHttpsOwnSocket() = runBlocking {
        Kotlinspect.installRuntime(null)
        Kotlinspect.configure { enabled = false }
        try {
            val client = OkHttpClient()
            val listener = AppListener { ws, text -> if (text == "hello") ws.close(1000, null) }
            val ws = client.kotlinspectWebSockets().newWebSocket(Request.Builder().url(server().socket().wsUrl()).build(), listener)
            assertTrue(listener.done.await(5, TimeUnit.SECONDS))
            assertTrue(ws::class.java.name.startsWith("okhttp3."), "OkHttp's socket: ${ws::class.java.name}")
            assertSame(ws, listener.sockets.first())
        } finally {
            Kotlinspect.configure { enabled = true }
        }
    }
}
