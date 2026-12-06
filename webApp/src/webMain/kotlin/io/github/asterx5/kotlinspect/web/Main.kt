package io.github.asterx5.kotlinspect.web

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeViewport
import io.github.asterx5.kotlinspect.Kotlinspect
import io.github.asterx5.kotlinspect.KotlinspectOverlay
import io.github.asterx5.kotlinspect.KotlinspectPlugin
import io.github.asterx5.kotlog.Kotlog
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport { WebSampleApp() }
}

@Composable
fun WebSampleApp() {
    val client = remember { HttpClient { install(KotlinspectPlugin) } }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("No request yet") }
    MaterialTheme {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.padding(24.dp)) {
                Text("Kotlinspect web sample", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text("On web Kotlinspect is a no-op in this version. Kotlinspect.isEnabled = ${Kotlinspect.isEnabled}")
                Spacer(Modifier.height(16.dp))
                Button(onClick = {
                    scope.launch {
                        status = try {
                            val response = client.get("https://jsonplaceholder.typicode.com/todos/1")
                            Kotlog.i("WebSample", "GET /todos/1 -> ${response.status.value}", layer = "datasource")
                            "HTTP ${response.status.value}: ${response.bodyAsText().take(120)}"
                        } catch (e: Exception) {
                            "Failed: ${e.message}"
                        }
                    }
                }) {
                    Text("GET /todos/1")
                }
                Spacer(Modifier.height(8.dp))
                Text(status)
            }
            // Renders nothing on web, as it does wherever Kotlinspect is disabled.
            KotlinspectOverlay()
        }
    }
}
