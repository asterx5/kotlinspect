// The Compose artifact (bubble, toast, inspector) from commonMain: built for Android, desktop and
// iOS (framework, macOS only), and as browser apps for JS and Wasm that render the overlay.
plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    id("org.jetbrains.compose")
    id("com.android.library")
}

val kotlinspectVersion = providers.gradleProperty("kotlinspectVersion").get()

kotlin {
    jvm()
    androidTarget()
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "CompatUi"
            isStatic = true
        }
    }
    js(IR) {
        browser {
            commonWebpackConfig { outputFileName = "compat.js" }
        }
        binaries.executable()
    }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "compat.js" }
        }
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            implementation("io.github.asterx5:kotlinspect:$kotlinspectVersion")
            implementation("org.jetbrains.compose.runtime:runtime:1.7.0")
            implementation("org.jetbrains.compose.foundation:foundation:1.7.0")
            implementation("org.jetbrains.compose.ui:ui:1.7.0")
        }
    }
}

android {
    namespace = "io.github.asterx5.kotlinspect.compat.ui"
    compileSdk = 34
    defaultConfig {
        minSdk = 24
    }
}
