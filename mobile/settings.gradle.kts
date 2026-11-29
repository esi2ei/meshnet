pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Official Signal Maven endpoint is used only when the opt-in AGPLv3 profile is enabled.
        maven(url = "https://build-artifacts.signal.org/libraries/maven/")
    }
}
rootProject.name = "MeshNet"
include(":app")
