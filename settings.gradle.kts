pluginManagement {
    repositories {
        google()
        // Google's mirror of Maven Central first: Central answers CI's shared addresses with 429
        // (Too Many Requests), which fails the build. What the mirror lacks comes from Central.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google's mirror of Maven Central first: Central answers CI's shared addresses with 429
        // (Too Many Requests), which fails the build. What the mirror lacks comes from Central.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}

rootProject.name = "ichor"
include(":app")
// The widget's status rules and the phone-to-watch payload, shared by :app and :wear.
include(":core-widget")
// Wear OS tile and complication, fed by the phone's snapshot over the Data Layer.
include(":wear")
// Generates the app's baseline profile on a device (`just baseline-profile`).
include(":baselineprofile")
