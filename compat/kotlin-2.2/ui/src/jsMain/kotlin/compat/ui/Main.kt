package compat.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.CanvasBasedWindow
import org.jetbrains.skiko.wasm.onWasmReady

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    logStart("js")
    onWasmReady {
        CanvasBasedWindow(canvasElementId = "ComposeTarget", title = "Kotlinspect compat (JS)") { CompatApp() }
    }
}
