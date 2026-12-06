rootProject.name = "Kotlinspect"

pluginManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        // The sample consumes Kotlinspect exactly as other apps do: from the published artifact.
        // Run ./gradlew :kotlinspect:publishToMavenLocal after changing the library.
        mavenLocal {
            content { includeGroup("io.github.asterx5") }
        }
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include(":androidApp")
include(":desktopApp")
include(":webApp")
include(":shared")
include(":kotlinspect")
include(":kotlinspect-core")
include(":kotlog")