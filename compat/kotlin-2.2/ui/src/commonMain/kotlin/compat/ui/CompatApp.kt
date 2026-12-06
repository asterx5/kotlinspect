package compat.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.asterx5.kotlinspect.Kotlinspect
import io.github.asterx5.kotlinspect.KotlinspectOverlay
import io.github.asterx5.kotlog.Kotlog

/** Common Compose code with Kotlinspect's overlay, as an app's root composable would have it. */
@Composable
fun CompatApp() {
    Box(Modifier.fillMaxSize()) {
        BasicText(
            "Kotlinspect compat app (Kotlin 2.2.0, Compose 1.7): enabled=${Kotlinspect.isEnabled}",
            Modifier.padding(16.dp),
        )
        KotlinspectOverlay()
    }
}

fun logStart(platform: String) {
    Kotlog.i("CompatUi", "started on $platform", layer = "ui")
}
