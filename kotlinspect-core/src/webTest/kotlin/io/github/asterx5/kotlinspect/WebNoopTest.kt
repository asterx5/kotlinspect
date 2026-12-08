package io.github.asterx5.kotlinspect

import io.github.asterx5.kotlinspect.internal.Platform
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Web is a no-op: every row of the contract (spec 3.3) on JS and Wasm. */
@OptIn(ExperimentalKotlinspectApi::class)
class WebNoopTest {
    @Test
    fun configurationIsAcceptedAndKotlinspectStaysDisabled() {
        Kotlinspect.configure {
            enabled = true
            allowInRelease = true
        }
        assertFalse(Kotlinspect.isEnabled)
        assertFalse(KotlinspectIngest.isEnabled)
        assertTrue(Platform.noticeShown, "the one-time console notice was printed")
    }

    @Test
    fun sessionApisReturnTheirDisabledValues() = runTest {
        assertNull(Kotlinspect.startSession("Checkout", tags = setOf("cart"), metadata = mapOf("k" to "v")))
        Kotlinspect.switchSession("x")
        Kotlinspect.clearSession("x")
        Kotlinspect.deleteSession("x")
        Kotlinspect.clearAll()
        Kotlinspect.addSessionTags("a", "b")
        Kotlinspect.putSessionMetadata("k", "v")
        assertNull(Kotlinspect.currentSession.first())
        assertEquals(emptyList(), Kotlinspect.sessions.first())
        assertEquals(emptyList(), Kotlinspect.calls.first())
        assertEquals(emptyList(), Kotlinspect.calls("x").first())
    }

    @Test
    fun observationFlowsAreConstant() = runTest {
        assertEquals(0, Kotlinspect.callCount.first())
        assertEquals(0, Kotlinspect.inFlightCount.first())
        assertEquals(0, Kotlinspect.logCount.first())
        assertEquals(0, Kotlinspect.errorCount.first())
        assertNull(Kotlinspect.latestCall.first())
    }

    @Test
    fun ktorPluginIsAPassThrough() = runTest {
        val with = exchange(installPlugin = true)
        val without = exchange(installPlugin = false)
        assertEquals(HttpStatusCode.OK, with.response.status)
        assertEquals("hello", with.body)
        assertEquals("1", with.response.headers["X-Test"])
        // Identical to a client without the plugin: what the server got, and what the app gets.
        assertEquals(without.sentHeaders, with.sentHeaders)
        assertEquals(without.body, with.body)
        assertEquals(without.attributeNames, with.attributeNames)
        assertEquals(without.interceptors, with.interceptors, "the plugin added no interceptors")
        assertTrue(with.attributeNames.none { it.startsWith("Kotlinspect") }, "no Kotlinspect attributes: ${with.attributeNames}")
    }

    @Test
    fun ingestReturnsTheSharedNoopHandle() {
        val request = CapturedRequest("GET", "https://example.test/x", emptyList(), null, 0)
        val handle = KotlinspectIngest.begin(request, CaptureSource.custom("web-test"))
        assertSame(handle, KotlinspectIngest.begin(request, CaptureSource.KTOR, sessionId = "s", operationName = "op"))
        handle.responseReceived(CapturedResponse(200, "OK", emptyList(), "http/1.1"))
        handle.completed(CapturedBody(ByteArray(0), 0, null), CapturedTimings(wait = 1), "127.0.0.1")
        handle.failed("boom")
        handle.cancelled()

        val socket = KotlinspectIngest.beginWebSocket(CapturedRequest("GET", "wss://example.test/live", emptyList(), null, 0), CaptureSource.custom("web-test"))
        assertSame(socket, KotlinspectIngest.beginWebSocket(request, CaptureSource.KTOR, sessionId = "s"))
        socket.opened(CapturedResponse(101, "Switching Protocols", emptyList(), null))
        socket.sentText("hi")
        socket.receivedBinary(3)
        socket.sentClose(1000, null)
        socket.closed(1000, "bye")
        socket.failed("late")
    }

    @Test
    fun harExportFailsAsNotSupported() = runTest {
        val bySession = Kotlinspect.exportHar("s")
        assertIs<HarExportResult.Failure>(bySession)
        assertEquals("not supported on web", bySession.reason)
        val byIds = Kotlinspect.exportHar(listOf("a", "b"))
        assertIs<HarExportResult.Failure>(byIds)
        assertEquals("not supported on web", byIds.reason)
    }

    @Test
    fun uiHasNothingToShow() {
        // KotlinspectOverlay (the Compose module) renders nothing when there is no host.
        assertNull(Kotlinspect.host())
        Kotlinspect.openInspector()
        Kotlinspect.openInspector("s")
        Kotlinspect.setBubbleVisible(true)
    }

    private class Exchange(
        val response: HttpResponse,
        val body: String,
        val sentHeaders: Map<String, List<String>>,
        val attributeNames: Set<String>,
        /** Interceptors per phase of the client's four pipelines. */
        val interceptors: Map<String, Int>,
    )

    private suspend fun exchange(installPlugin: Boolean): Exchange {
        var sent: Map<String, List<String>> = emptyMap()
        val engine = MockEngine { request ->
            sent = request.headers.entries().associate { it.key to it.value }
            respond("hello", HttpStatusCode.OK, headersOf("X-Test", "1"))
        }
        val client = HttpClient(engine) {
            if (installPlugin) {
                install(KotlinspectPlugin) { session = "web" }
            }
        }
        val response = client.get("https://example.test/x") { header("X-App", "a") }
        val body = response.bodyAsText()
        val names = response.call.attributes.allKeys.map { it.name }.toSet()
        val interceptors = listOf(
            "request" to client.requestPipeline,
            "send" to client.sendPipeline,
            "receive" to client.receivePipeline,
            "response" to client.responsePipeline,
        ).flatMap { (name, pipeline) ->
            pipeline.items.map { phase -> "$name.${phase.name}" to pipeline.interceptorsForPhase(phase).size }
        }.toMap()
        client.close()
        return Exchange(response, body, sent, names, interceptors)
    }
}
