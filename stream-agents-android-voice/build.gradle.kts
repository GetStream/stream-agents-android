plugins {
    alias(libs.plugins.stream.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.wire)
}

android {
    namespace = "io.getstream.agents.android.voice"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        minSdk = libs.versions.minSdk.get().toInt()
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        // Compose runtime traces through android.os stubs in JVM tests.
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.useJUnitPlatform()
            test.systemProperty("junit.jupiter.execution.timeout.default", "60s")
        }
    }
}

/**
 * Writes the WebRTC release this module is built on, which a join tells the SFU, as an internal
 * constant read from the version catalogue: the two cannot differ, and AGP's BuildConfig would be a
 * public class.
 */
abstract class WebRtcVersion : DefaultTask() {
    @get:Input abstract val version: Property<String>

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun write() {
        val dir = output.get().dir("io/getstream/agents/android/voice/internal/sfu").asFile
        dir.mkdirs()
        dir.resolve("WebRtcVersion.kt").writeText(
            "package io.getstream.agents.android.voice.internal.sfu\n\n" +
                "/** The release of the WebRTC library this module is built on. */\n" +
                "internal const val WEBRTC_VERSION: String = \"${version.get()}\"\n",
        )
    }
}

val webRtcVersion = tasks.register<WebRtcVersion>("webRtcVersion") {
    version = libs.versions.stream.webrtc.audioonly
}

androidComponents {
    onVariants { variant ->
        variant.sources.java?.addGeneratedSourceDirectory(webRtcVersion, WebRtcVersion::output)
    }
}

kotlin {
    explicitApi()
    compilerOptions {
        // kotlin.time.Instant and Clock are stable from Kotlin 2.3; on 2.2 they need this.
        optIn.add("kotlin.time.ExperimentalTime")
        // Stream's Android core marks what this SDK uses of it internal to Stream's SDKs.
        optIn.add("io.getstream.android.core.annotations.StreamInternalApi")
    }
}

/**
 * The SFU's protocol, generated from the copies in src/main/proto (proto/SOURCE names the Stream
 * Video release; refresh them with scripts/sync-sfu-protos.sh). Each file's java_package puts the
 * classes under io.getstream.agents.android.voice.internal.sfu.proto, apart from Stream Video's.
 * Only what an audio call reaches is generated: the socket's two envelopes and the Twirp calls the
 * client makes. No service stubs: the Twirp client is hand-written.
 */
wire {
    sourcePath { srcDir("src/main/proto") }
    root(
        "stream.video.sfu.event.SfuRequest",
        "stream.video.sfu.event.SfuEvent",
        "stream.video.sfu.signal.SetPublisherRequest",
        "stream.video.sfu.signal.SetPublisherResponse",
        "stream.video.sfu.signal.SendAnswerRequest",
        "stream.video.sfu.signal.SendAnswerResponse",
        "stream.video.sfu.signal.UpdateMuteStatesRequest",
        "stream.video.sfu.signal.UpdateMuteStatesResponse",
        "stream.video.sfu.signal.ICERestartRequest",
        "stream.video.sfu.signal.ICERestartResponse",
        "stream.video.sfu.signal.ICETrickleResponse",
        "stream.video.sfu.models.ICETrickle",
    )
    kotlin { rpcRole = "none" }
}

/**
 * The Wire plugin adds the runtime of its own version to `api`, and has no switch for it. That is
 * the 5.x the catalogue keeps the plugin on, whose decoder crashes on a malformed message, and it
 * would be published as this module's dependency beside the one below. It is taken out again, so
 * the only Wire runtime this module declares, in every form it is published in, is the catalogue's
 * `wire-runtime`, and as `implementation`: the generated classes are internal, and no Wire type is
 * part of this module's API.
 */
afterEvaluate {
    configurations.named("api") {
        dependencies.removeIf { it.group == "com.squareup.wire" && it.name == "wire-runtime" }
    }
}

dependencies {
    api(project(":stream-agents-android-core"))
    // The design tokens and the call time the voice UI shares with the chat. Never `api`: no ui
    // type is part of this module's API.
    implementation(project(":stream-agents-android-ui"))
    // The audio-only WebRTC the SFU client is built on. Never `api`: no WebRTC type is part of
    // this SDK's API.
    implementation(libs.stream.webrtc.audioonly)
    compileOnly(libs.piccolo)
    implementation(libs.wire.runtime)
    implementation(libs.audioswitch)
    // ProcessLifecycleOwner, which core already brings: this adds no artifact to an app.
    implementation(libs.lifecycle.process)
    // Stream's socket primitives for the SFU. Never `api`: none of its types is part of this
    // SDK's API.
    implementation(libs.stream.android.core)
    implementation(libs.stream.android.core.annotations)
    api(platform(libs.compose.bom))
    api(libs.compose.foundation)
    api(libs.compose.material3)
    api(libs.compose.runtime)
    api(libs.compose.ui)
    api(libs.compose.ui.tooling.preview)
    api(libs.lifecycle.runtime.compose)
    implementation(libs.activity.compose)
    implementation(libs.compose.material.icons)
    implementation(libs.lifecycle.viewmodel.compose)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.piccolo)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.org.json)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.ktor.server.cio)
    testImplementation(libs.ktor.server.websockets)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    // Declares the ComponentActivity the Compose test rule starts.
    testImplementation(libs.compose.ui.test.manifest)
    testRuntimeOnly(libs.junit.vintage.engine)
}
