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
    }
}

rootProject.name = "RingAgent"

include(":app")
include(":core-protocol")
include(":core-network")
include(":core-media")
include(":feature-call")
include(":feature-wakeup")
