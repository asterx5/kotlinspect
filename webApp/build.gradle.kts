// The web sample (not published): a Compose web app with Kotlinspect's overlay and the Ktor plugin,
// as a browser app for JS and Wasm. On web Kotlinspect is a no-op; this shows that it drops into a
// web project's common code. Run: ./gradlew :webApp:wasmJsBrowserDevelopmentRun
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    js(IR) {
        browser {
            commonWebpackConfig { outputFileName = "webApp.js" }
        }
        binaries.executable()
    }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "webApp.js" }
        }
        binaries.executable()
    }

    sourceSets {
        webMain.dependencies {
            implementation(libs.kotlinspect)
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.js)
        }
    }
}
