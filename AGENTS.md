# AGENTS.md

Guidance for AI coding agents working in this repository.

## Project

The Stream Agents SDK for Android, talking to the Stream Agents router in
[GetStream/Agents](https://github.com/GetStream/Agents). Libraries are published as
`io.getstream:stream-agents-android-*`; packages are `io.getstream.agents.android.*`.

| Module | Contents |
| --- | --- |
| `stream-agents-android-core` | Headless client: HTTP, the session socket, sessions, tools, state, Stream Chat. No Compose, no WebRTC. |
| `stream-agents-android-ui` | Jetpack Compose chat UI and `AgentSessionState`. |
| `stream-agents-android-voice` | Voice sessions over Stream's SFU, on whichever transport the app ships; camera frames for vision through Camera2, local only; and the Compose voice UI. No WebRTC. The only module with `RECORD_AUDIO`. |
| `stream-agents-android-voice-webrtc`, `stream-agents-android-voice-piccolo` | The two voice transports: the SFU client on the audio-only WebRTC, and Piccolo. An app ships exactly one, found with `ServiceLoader`. |
| `stream-agents-android-openui`, `stream-agents-android-a2ui` | Renderers for the UI an agent writes. |
| `stream-agents-android-sample` | Juno, the sample assistant app (not published). |
| `stream-agents-android-{demo,default,lix}-sample` | More sample apps (not published): the demo with device tools, the default composables, and LIX's custom design. |

`spec/` holds copies of the GetStream/Agents files the SDK is generated and tested against
(`spec/SOURCE` names the commit). Refresh them with `scripts/sync-spec.sh`; never edit them by hand.
The models in `stream-agents-android-core/.../generated` are written by `uv run generate.py`;
never edit them by hand either.

Before changing the SDK, read `.claude/skills/sdk-kotlin/SKILL.md`. Cross-SDK rules (naming,
what a client may call) live in the `sdk` skill of GetStream/Agents.

## Build

- The toolchain of the other Stream Android SDKs: AGP 8 with the `kotlin-android` plugin, Kotlin 2.2,
  JVM 11 bytecode, JDK 17 (versions in `gradle/libs.versions.toml` and the Gradle wrapper).
- `compileSdk`/`minSdk` come from `gradle/libs.versions.toml` (35 / 24; the sample alone compiles against 36).
- Build logic comes from the Stream build conventions plugins (`io.getstream.project`,
  `io.getstream.android.library`, `io.getstream.android.application`), configured in the root
  `build.gradle.kts` (`streamProject {}`). The binary compatibility validator is applied at the root
  (`apiValidation {}`).

## Commands

- Format: `./gradlew spotlessApply` (ktfmt, kotlinlang style, license headers)
- Static checks: `./gradlew spotlessCheck lint apiCheck`
- Unit tests with coverage: `./gradlew :testCoverage`
- Update public API dumps after an intended API change: `./gradlew apiDump`
- Regenerate the models: `uv run generate.py` (`--check` to only verify the operation list)

## Conventions

- Robolectric tests pin `@Config(sdk = [34])`: newer SDKs need JDK 21, and CI runs JDK 17.
- Public API uses explicit API mode; every public API change needs an updated `api/*.api` dump.
- Pull requests target `develop`. The PR title is plain prose and becomes the release-note line;
  add exactly one `pr:*` label.
- Don't edit the library version in `gradle.properties`: releases bump it.
