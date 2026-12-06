package compat

import io.github.asterx5.kotlinspect.Kotlinspect
import io.github.asterx5.kotlinspect.KotlinspectPlugin
import io.github.asterx5.kotlinspect.RetentionPolicy
import io.github.asterx5.kotlog.Kotlog
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine

// Common code, compiled for Android, desktop, iOS, JS and Wasm.

/** A Ktor client with the Kotlinspect plugin. */
fun compatClient(engine: HttpClientEngine): HttpClient = HttpClient(engine) {
    install(KotlinspectPlugin)
}

/** Configuration as an app would write it; in memory, so the check leaves no database behind. */
fun configureKotlinspect() {
    Kotlinspect.configure {
        retention = RetentionPolicy.InMemoryOnly
        desktopAppName = "kotlinspect-compat"
        redactHeaders("X-Compat-Token")
    }
    Kotlog.i("Compat", "Kotlinspect configured", layer = "app")
}
