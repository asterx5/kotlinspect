// An app on the oldest Kotlin 2.2 release each platform supports, with every platform Kotlinspect
// publishes and Kotlinspect in commonMain. It uses the library as apps do: from Maven (Local), not
// from source. Web, desktop and Android work from 2.2.0 (the default here); iOS from 2.2.20, run
// with -PcompatKotlinVersion=2.2.20. See ../README.md.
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
