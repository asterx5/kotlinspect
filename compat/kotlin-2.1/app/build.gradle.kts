// Kotlin 2.1.20 and Kotlinspect's other minimum versions (Compose 1.7, Ktor 3.0, coroutines 1.9),
// for the platforms that support them: Android and desktop. iOS and web need Kotlin 2.2
// (../kotlin-2.2).
plugins {
    kotlin("multiplatform") version "2.1.20"
    kotlin("plugin.compose") version "2.1.20"
    id("com.android.library") version "8.7.3"
}

val kotlinspectVersion = providers.gradleProperty("kotlinspectVersion").get()

kotlin {
    jvm()
    androidTarget()

    sourceSets {
        commonMain.dependencies {
            // The Compose artifact: brings kotlinspect-core and Kotlog with it.
            implementation("io.github.asterx5:kotlinspect:$kotlinspectVersion")
            implementation("org.jetbrains.compose.runtime:runtime:1.7.0")
            implementation("org.jetbrains.compose.foundation:foundation:1.7.0")
            implementation("org.jetbrains.compose.ui:ui:1.7.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("io.ktor:ktor-client-mock:3.0.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
        }
    }
}

android {
    namespace = "io.github.asterx5.kotlinspect.compat"
    compileSdk = 34
    defaultConfig {
        minSdk = 24
    }
}
