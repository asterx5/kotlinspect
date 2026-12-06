// An app on the oldest Kotlin the iOS and web parts of Kotlinspect support (2.2.0), with every
// platform Kotlinspect publishes and Kotlinspect in commonMain. It uses the library as apps do:
// from Maven (Local), not from source. See ../README.md.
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

rootProject.name = "kotlinspect-compat-kotlin-2.2"
include(":core", ":ui")
