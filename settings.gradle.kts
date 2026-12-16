pluginManagement {
    repositories {
        google()
        // Shared GitHub runners can hit Maven Central's IP rate limit.
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        if (System.getenv("GITHUB_ACTIONS") == "true") {
            maven { url = uri("https://maven-central.storage-download.googleapis.com/maven2/") }
        }
        mavenCentral()
    }
}

rootProject.name = "AstraX"
include(":app")
