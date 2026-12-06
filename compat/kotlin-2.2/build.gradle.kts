// Kotlin 2.2 (compatKotlinVersion, set in settings) and otherwise Kotlinspect's own minimum
// versions (Compose 1.7, Ktor 3.0, coroutines 1.9): nothing newer than an app at the floor has.
plugins {
    kotlin("multiplatform") apply false
    kotlin("plugin.compose") apply false
    id("com.android.library") version "8.11.1" apply false
    // Unpacks Compose's Skia runtime (skiko) into web builds, as in any Compose web app.
    id("org.jetbrains.compose") version "1.7.3" apply false
}
