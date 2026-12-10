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
        maven("https://stream-io-repo.com") {
            content {
                includeGroup("io.getstream")
            }
        }
    }
}

rootProject.name = "stream-agents-android"

buildCache {
    local {
        isEnabled = !System.getenv().containsKey("CI") ||
            System.getenv("GRADLE_LOCAL_BUILD_CACHE") == "true"
    }
}
