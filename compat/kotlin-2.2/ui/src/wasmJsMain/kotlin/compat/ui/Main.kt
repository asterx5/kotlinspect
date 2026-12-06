package compat.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.CanvasBasedWindow

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    logStart("wasmJs")
    CanvasBasedWindow(canvasElementId = "ComposeTarget", title = "Kotlinspect compat (Wasm)") { CompatApp() }
}
