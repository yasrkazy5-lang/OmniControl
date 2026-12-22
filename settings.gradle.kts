pluginManagement {
    repositories {
        google()
        mavenCentral()
        // Mirror of Maven Central. Used when the primary host rate-limits us (HTTP 429).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Mirror of Maven Central. Used when the primary host rate-limits us (HTTP 429).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

rootProject.name = "OmniControl"
include(":app")
