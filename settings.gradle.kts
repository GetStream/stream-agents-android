pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        maven("https://stream-io-repo.com") {
            content {
                includeGroupAndSubgroups("io.getstream")
            }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository {
                maven("https://raw.githubusercontent.com/GetStream/PiccoloRTC/maven")
            }
            filter { includeModule("io.getstream.piccolo", "piccolo") }
        }
        maven("https://stream-io-repo.com") {
            content {
                includeGroup("io.getstream")
            }
        }
    }
}

rootProject.name = "stream-agents-android"

include(":stream-agents-android-core")
include(":stream-agents-android-ui")
include(":stream-agents-android-voice")
include(":stream-agents-android-openui")
include(":stream-agents-android-a2ui")
include(":stream-agents-android-sample")
include(":stream-agents-android-demo-sample")
include(":stream-agents-android-default-sample")
include(":stream-agents-android-lix-sample")
include(":metrics:stream-agents-android-metrics")

buildCache {
    local {
        isEnabled = !System.getenv().containsKey("CI") ||
            System.getenv("GRADLE_LOCAL_BUILD_CACHE") == "true"
    }
}
