pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content { includeGroup("com.github.nuitsjp.muse-gadget-android") }
        }
    }
}

rootProject.name = "RingAgent"

include(":app")
include(":core-protocol")
include(":core-network")
include(":core-media")
include(":feature-call")
include(":feature-wakeup")
include(":feature-root")
