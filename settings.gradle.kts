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
    }
}
include(":design")
rootProject.name = "MiniAppPlatform"
include(":core", ":app", ":studio", ":studio:connection", ":studio:http")
