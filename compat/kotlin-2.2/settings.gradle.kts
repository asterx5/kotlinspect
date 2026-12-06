// An app on the oldest Kotlin 2.2 release each platform supports, with every platform Kotlinspect
// publishes and Kotlinspect in commonMain. It uses the library as apps do: from Maven (Local), not
// from source. 2.2.0 by default; -PcompatKotlinVersion=<version> tries another release.
// See ../README.md.
pluginManagement {
    val compatKotlinVersion: String by settings
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        kotlin("multiplatform") version compatKotlinVersion
        kotlin("plugin.compose") version compatKotlinVersion
    }
}

dependencyResolutionManagement {
    repositories {
        mavenLocal {
            content { includeGroup("io.github.asterx5") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "kotlinspect-compat-kotlin-2.2"
include(":core", ":ui")
