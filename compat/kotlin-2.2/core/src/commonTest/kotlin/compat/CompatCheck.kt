package compat

import io.github.asterx5.kotlinspect.ExperimentalKotlinspectApi
import io.github.asterx5.kotlinspect.HarExportResult
import io.github.asterx5.kotlinspect.Kotlinspect
import io.github.asterx5.kotlog.Kotlog
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Uses Kotlinspect from common code as an app does: configure, a Ktor call through the plugin,
 * Kotlog, and the observation API. Where Kotlinspect runs ([expectEnabled]) the call is recorded;
 * on web it is a no-op and the call still goes through untouched.
 */
@OptIn(ExperimentalKotlinspectApi::class)
suspend fun checkKotlinspect(expectEnabled: Boolean) {
    configureKotlinspect()
    assertEquals(expectEnabled, Kotlinspect.isEnabled, "Kotlinspect.isEnabled")

    val engine = MockEngine {
        respond("""{"ok":true}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
    }
    val client = compatClient(engine)
    val response = client.get("https://example.test/compat?x=1") { header("X-Compat-Token", "secret") }
    assertEquals(HttpStatusCode.OK, response.status)
    assertEquals("""{"ok":true}""", response.bodyAsText())
    Kotlog.d("Compat", "request done", layer = "datasource")

    if (expectEnabled) {
        // Recording happens off the caller's thread: wait (real time) for the call to land.
        val call = withContext(Dispatchers.Default) {
            withTimeout(15_000) { Kotlinspect.calls.first { list -> list.any { it.path == "/compat" && it.statusCode != null } } }
        }.first { it.path == "/compat" }
        assertEquals(200, call.statusCode)
        assertEquals("GET", call.method)
        assertTrue(Kotlinspect.callCount.first() >= 1)
    } else {
        assertEquals(0, Kotlinspect.callCount.first())
        assertEquals(emptyList(), Kotlinspect.calls.first())
        val har = Kotlinspect.exportHar("compat")
        assertIs<HarExportResult.Failure>(har)
        assertEquals("not supported on web", har.reason)
    }
    client.close()
}
