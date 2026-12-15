pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral(); maven { url = uri("https://jitpack.io") }
        exclusiveContent {
            forRepository { ivy {
                url = uri("https://raw.githubusercontent.com/spotify/android-sdk/v0.8.0-appremote_v2.1.0-auth/app-remote-lib/")
                patternLayout { artifact("spotify-app-remote-release-[revision].[ext]") }
                metadataSources { artifact() }
            } }
            filter { includeModule("com.spotify.android", "app-remote") }
        }
    }
}
rootProject.name = "SONORA"
include(":app", ":prototype", ":core-audio")
