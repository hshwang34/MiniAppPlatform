pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        // LiveKit needs one library that is only published here. Nothing else may come from it.
        exclusiveContent {
            forRepository { maven("https://jitpack.io") }
            filter { includeModule("com.github.davidliu", "audioswitch") }
        }
    }
}
include(":design")
rootProject.name = "MiniAppPlatform"
include(":catalog", ":core", ":app", ":assistant", ":assistant:door", ":companion")
include(":studio", ":studio:connection", ":studio:http")
include(":phone-agent:harness", ":phone-agent:android")

// What a person sees, without the parts that make it work. The demo fills the screens with sample data.
include(":screens", ":demo")
