# Stream Agents Android SDK

![Android CI](https://github.com/GetStream/stream-agents-android/actions/workflows/android.yml/badge.svg)
![API 24+](https://img.shields.io/badge/API-24%2B-brightgreen.svg)

The official Android SDK for [Stream Agents](https://getstream.io).

## Installation

The SDK is published to the Stream Maven repository:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://stream-io-repo.com") {
            content { includeGroup("io.getstream") }
        }
    }
}
```

```kotlin
// build.gradle.kts
dependencies {
    implementation("io.getstream:stream-agents-android-core:<version>")
    implementation("io.getstream:stream-agents-android-ui:<version>")
    implementation("io.getstream:stream-agents-android-voice:<version>")
}
```
