// An Android and desktop app on the oldest Kotlin those platforms support (2.1.20), with
// Kotlinspect in commonMain. It uses the library as apps do: from Maven (Local), not from source.
// See ../README.md.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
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

rootProject.name = "kotlinspect-compat-kotlin-2.1"
include(":app")
