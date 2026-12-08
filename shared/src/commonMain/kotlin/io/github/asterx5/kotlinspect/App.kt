package io.github.asterx5.kotlinspect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.asterx5.kotlog.Kotlog
import io.github.asterx5.kotlog.LogLayer
import io.github.asterx5.kotlog.LogLevel
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.utils.io.readRemaining
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val client = HttpClient {
    install(KotlinspectPlugin)
    install(WebSockets)
    install(HttpTimeout) { requestTimeoutMillis = 15_000 }
}

private const val HTTPBIN = "https://httpbin.org"
private const val ECHO_SOCKET = "wss://echo.websocket.org"
private const val GRAPHQL = "https://countries.trevorblades.com/graphql"
private const val TAG = "Sample"

/** Runs [block] and reports failures in the status line instead of crashing. */
private fun CoroutineScope.call(onStatus: (String) -> Unit, label: String, block: suspend () -> Unit) = launch {
    onStatus("$label…")
    Kotlog.d(TAG, "Starting $label", LogLayer.Datasource.value)
    try {
        block()
        onStatus("$label done")
        Kotlog.i(TAG, "$label done", LogLayer.Repository.value)
    } catch (e: Throwable) {
        onStatus("$label: ${e::class.simpleName}")
        Kotlog.e(TAG, "$label failed: ${e.message}", LogLayer.Repository.value, e)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun App() {
    MaterialTheme {
        val scope = rememberCoroutineScope()
        var status by remember { mutableStateOf("Tap a button to make a call") }
        var bubbleVisible by remember { mutableStateOf(true) }
        var screen by remember { mutableStateOf(0) }
        // 0 = automatic bubble, 1 = KotlinspectOverlay in this layout, 2 = the same scoped to one session
        var overlayMode by remember { mutableStateOf(0) }
        var scopedSession by remember { mutableStateOf<String?>(null) }
        val onStatus: (String) -> Unit = { status = it }
        val retrofit = remember { retrofitDemo() }
        var socket by remember { mutableStateOf<DefaultClientWebSocketSession?>(null) }
        var sent by remember { mutableStateOf(0) }

        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .safeContentPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Kotlinspect sample", style = MaterialTheme.typography.headlineSmall)
            LiveIndicator()
            PrimaryTabRow(selectedTabIndex = screen) {
                Tab(selected = screen == 0, onClick = { screen = 0 }, text = { Text("Playground") })
                Tab(selected = screen == 1, onClick = { screen = 1 }, text = { Text("Request builder") })
                if (retrofit != null) Tab(selected = screen == 2, onClick = { screen = 2 }, text = { Text("Retrofit") })
            }
            if (screen == 1) {
                RequestBuilderScreen(client)
                return@Column
            }
            if (screen == 2 && retrofit != null) {
                RetrofitScreen(retrofit)
                return@Column
            }
            Text(status, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)

            Section("Calls") {
                Button(onClick = {
                    scope.call(onStatus, "GET JSON") { client.get("https://jsonplaceholder.typicode.com/todos/1").bodyAsText() }
                }) { Text("GET JSON") }
                Button(onClick = {
                    scope.call(onStatus, "POST login") {
                        client.post("$HTTPBIN/post") {
                            contentType(ContentType.Application.Json)
                            header("Authorization", "Bearer super-secret-token")
                            setBody("""{"username":"ahmed","password":"hunter2"}""")
                        }.bodyAsText()
                    }
                }) { Text("POST login") }
                Button(onClick = { scope.call(onStatus, "404") { client.get("$HTTPBIN/status/404") } }) { Text("404") }
                Button(onClick = { scope.call(onStatus, "500") { client.get("$HTTPBIN/status/500") } }) { Text("500") }
                Button(onClick = {
                    scope.call(onStatus, "Bad host") { client.get("https://does-not-exist.kotlinspect.invalid/") }
                }) { Text("Network failure") }
                Button(onClick = { scope.call(onStatus, "Slow (3s)") { client.get("$HTTPBIN/delay/3") } }) { Text("Slow 3s") }
                Button(onClick = { scope.call(onStatus, "Image") { client.get("$HTTPBIN/image/png") } }) { Text("Binary image") }
                Button(onClick = {
                    scope.call(onStatus, "Stream") {
                        client.prepareGet("$HTTPBIN/stream/20").execute { it.bodyAsChannel().readRemaining() }
                    }
                }) { Text("Streaming") }
                Button(onClick = {
                    val job = scope.call(onStatus, "Cancelled call") { client.get("$HTTPBIN/delay/5") }
                    scope.launch {
                        delay(700)
                        job.cancel()
                        status = "Cancelled call cancelled"
                    }
                }) { Text("Cancel mid-flight") }
                Button(onClick = {
                    repeat(6) { i ->
                        scope.call(onStatus, "Burst") { client.get("https://jsonplaceholder.typicode.com/posts/${i + 1}") }
                    }
                }) { Text("Burst ×6") }
            }

            Section("WebSocket") {
                Button(enabled = socket == null, onClick = {
                    scope.call(onStatus, "Open WebSocket") {
                        val session = client.webSocketSession(ECHO_SOCKET)
                        socket = session
                        // Read everything the server sends, as a real app would.
                        scope.launch {
                            try {
                                for (frame in session.incoming) Unit
                            } finally {
                                if (socket === session) socket = null
                                status = "WebSocket closed"
                            }
                        }
                    }
                }) { Text("Open WebSocket") }
                Button(enabled = socket != null, onClick = {
                    scope.call(onStatus, "Send text") { socket?.send("Hello #${++sent}") }
                }) { Text("Send text") }
                Button(enabled = socket != null, onClick = {
                    scope.call(onStatus, "Send JSON") {
                        socket?.send("""{"type":"chat","id":${++sent},"text":"Hi there","tags":["demo","kotlinspect"]}""")
                    }
                }) { Text("Send JSON") }
                Button(enabled = socket != null, onClick = {
                    scope.call(onStatus, "Send binary") { socket?.send(Frame.Binary(true, ByteArray(64) { it.toByte() })) }
                }) { Text("Send binary") }
                Button(enabled = socket != null, onClick = {
                    scope.call(onStatus, "Burst ×20") { repeat(20) { socket?.send("Burst message ${it + 1}") } }
                }) { Text("Burst ×20") }
                OutlinedButton(enabled = socket != null, onClick = {
                    scope.call(onStatus, "Close WebSocket") {
                        socket?.close()
                        socket = null
                    }
                }) { Text("Close") }
            }

            Section("GraphQL") {
                Button(onClick = {
                    scope.call(onStatus, "GraphQL query") {
                        client.post(GRAPHQL) {
                            contentType(ContentType.Application.Json)
                            setBody(
                                """{"operationName":"Country","variables":{"code":"BR"},""" +
                                    """"query":"query Country(${'$'}code: ID!) { country(code: ${'$'}code) { name capital emoji } }"}""",
                            )
                        }.bodyAsText()
                    }
                }) { Text("Query") }
                Button(onClick = {
                    scope.call(onStatus, "GraphQL error") {
                        client.post(GRAPHQL) {
                            contentType(ContentType.Application.Json)
                            setBody("""{"query":"query Broken { country(code: \"BR\") { notAField } }"}""")
                        }.bodyAsText()
                    }
                }) { Text("Query with errors") }
            }

            Section("Logs") {
                OutlinedButton(onClick = {
                    Kotlog.v("Feed", "Rendering 20 rows", LogLayer.UI.value)
                    Kotlog.d("Feed", "Loaded page 1 from cache", LogLayer.Datasource.value)
                    Kotlog.i("Auth", "Signed in as demo", LogLayer.Repository.value)
                    Kotlog.w("Cart", "Coupon expired, ignoring it", LogLayer.Usecase.value)
                    Kotlog.e("Checkout", "Payment declined", LogLayer.ViewModel.value, IllegalStateException("card_declined"))
                    Kotlog.wtf("Checkout", "Order total is negative")
                    status = "Logged one entry per level"
                }) { Text("One of each level") }
                OutlinedButton(onClick = {
                    repeat(10) { i -> Kotlog.log(LogLevel.Debug, "Sync", "Synced item ${i + 1} of 10", "worker") }
                    status = "Logged 10 entries with a custom layer"
                }) { Text("Burst ×10") }
            }

            Section("Sessions") {
                OutlinedButton(onClick = {
                    scope.call(onStatus, "Checkout call") {
                        client.get("https://jsonplaceholder.typicode.com/users/1") { kotlinspectSession("checkout") }
                    }
                }) { Text("Call → \"checkout\"") }
                OutlinedButton(onClick = {
                    scope.call(onStatus, "Onboarding calls") {
                        withKotlinspectSession("onboarding") {
                            client.get("https://jsonplaceholder.typicode.com/users/2")
                            client.get("https://jsonplaceholder.typicode.com/albums/2")
                        }
                    }
                }) { Text("Scope → \"onboarding\"") }
                OutlinedButton(onClick = {
                    Kotlinspect.startSession(name = "Manual test", tags = setOf("demo"), metadata = mapOf("build" to "sample"))
                    status = "Started session \"Manual test\""
                }) { Text("New session") }
            }

            Section("UI") {
                OutlinedButton(onClick = { Kotlinspect.openInspector() }) { Text("Open inspector") }
                OutlinedButton(onClick = {
                    bubbleVisible = !bubbleVisible
                    Kotlinspect.setBubbleVisible(bubbleVisible)
                }) { Text(if (bubbleVisible) "Hide bubble" else "Show bubble") }
            }

            Section("Overlay") {
                FilterChip(selected = overlayMode == 0, onClick = { overlayMode = 0 }, label = { Text("Automatic") })
                FilterChip(selected = overlayMode == 1, onClick = { overlayMode = 1 }, label = { Text("In layout") })
                FilterChip(
                    selected = overlayMode == 2,
                    onClick = {
                        if (scopedSession == null) scopedSession = Kotlinspect.startSession(name = "Scoped overlay demo")
                        overlayMode = 2
                    },
                    label = { Text("In layout, one session") },
                )
            }
        }

        // Placing the overlay in the layout hides the automatic one while it is shown.
        when (overlayMode) {
            1 -> KotlinspectOverlay()
            2 -> KotlinspectOverlay(sessionId = scopedSession)
        }
        }
    }
}

/** A custom indicator built only from the public observation API. */
@Composable
private fun LiveIndicator() {
    val count by Kotlinspect.callCount.collectAsState(0)
    val inFlight by Kotlinspect.inFlightCount.collectAsState(0)
    val errors by Kotlinspect.errorCount.collectAsState(0)
    val latest by Kotlinspect.latestCall.collectAsState(null)
    val session by Kotlinspect.currentSession.collectAsState(null)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(
                if (Kotlinspect.isEnabled) "Session: ${session?.name ?: "…"}" else "Kotlinspect is disabled",
                style = MaterialTheme.typography.titleSmall,
            )
            Text("$count calls · $inFlight in flight · $errors errors", fontFamily = FontFamily.Monospace)
            latest?.let {
                Text(
                    "Latest: ${it.method} ${it.path} → ${it.statusCode ?: it.state}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

/** Retrofit calls on an OkHttp client with KotlinspectInterceptor (Android and desktop). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RetrofitScreen(demo: RetrofitDemo) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("These calls go through Retrofit and OkHttp, recorded by KotlinspectInterceptor; the WebSocket by kotlinspectWebSockets().") }
    fun run(label: String, call: suspend () -> String) {
        status = "$label…"
        Kotlog.d("Retrofit", "Starting $label")
        scope.launch {
            status = try {
                "$label: ${call()}"
            } catch (e: Throwable) {
                "$label: ${e::class.simpleName}"
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(status, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { run("GET JSON") { demo.getJson() } }) { Text("GET JSON") }
            Button(onClick = { run("POST JSON") { demo.postJson() } }) { Text("POST JSON") }
            Button(onClick = { run("404") { demo.notFound() } }) { Text("404") }
            Button(onClick = { run("Timeout") { demo.timeout() } }) { Text("Timeout (2s)") }
            Button(onClick = { run("OkHttp WebSocket") { demo.webSocket() } }) { Text("OkHttp WebSocket") }
        }
    }
}
