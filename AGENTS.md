# AGENTS.md

Guidance for AI coding agents working in this repository.

## Project

The Stream Agents SDK for Android. Libraries are published as `io.getstream:stream-agents-android-*`.

## Build

- Gradle 9.7.1, AGP 9.4.1 with built-in Kotlin (no `kotlin-android` plugin), Kotlin 2.4.20, JDK 17.
- `compileSdk`/`minSdk` come from `gradle/libs.versions.toml` (37 / 24).
- Build logic comes from the Stream build conventions plugins (`io.getstream.project`,
  `io.getstream.android.library`, `io.getstream.android.application`), configured in the root
  `build.gradle.kts` (`streamProject {}`).

## Commands

- Format: `./gradlew spotlessApply` (ktfmt, kotlinlang style, license headers)
- Static checks: `./gradlew spotlessCheck lint apiCheck`
- Unit tests with coverage: `./gradlew :testCoverage`
- Update public API dumps after an intended API change: `./gradlew apiDump`

## Conventions

- Public API uses explicit API mode; every public API change needs an updated `api/*.api` dump.
- Pull requests target `develop`. The PR title is plain prose and becomes the release-note line;
  add exactly one `pr:*` label.
- Don't edit the library version in `gradle.properties`: releases bump it.
