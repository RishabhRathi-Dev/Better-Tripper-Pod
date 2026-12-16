pluginManagement {
    repositories {
        google()
        // The Kotlin plugin marker checksums are pinned to Maven Central.
        // The Plugin Portal serves different POMs for the same versions.
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "betterTripperPod"
include(":app", ":core")
