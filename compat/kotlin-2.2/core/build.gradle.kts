// kotlinspect-core and Kotlog from commonMain, checked at run time on every platform that can run
// tests here: desktop, iOS (simulator, macOS only), JS and Wasm (Node). Android is built.
plugins {
    kotlin("multiplatform")
    id("com.android.library")
}

val kotlinspectVersion = providers.gradleProperty("kotlinspectVersion").get()

kotlin {
    jvm()
    androidTarget()
    iosArm64()
    iosSimulatorArm64()
    js(IR) {
        nodejs()
    }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        nodejs()
    }

    sourceSets {
        commonMain.dependencies {
            implementation("io.github.asterx5:kotlinspect-core:$kotlinspectVersion")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("io.ktor:ktor-client-mock:3.0.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
        }
    }
}

android {
    namespace = "io.github.asterx5.kotlinspect.compat.core"
    compileSdk = 34
    defaultConfig {
        minSdk = 24
    }
}
