// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.stream.project)
    alias(libs.plugins.stream.android.library) apply false
    alias(libs.plugins.stream.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.wire) apply false
    alias(libs.plugins.binary.compatibility.validator)
    alias(libs.plugins.arturbosch.detekt) apply true
}

streamProject {
    repositoryName = "stream-agents-android"

    spotless {
        useKtfmt = true
        // generate.py writes these; its --check compares them byte for byte.
        excludePatterns = setOf("**/generated/**")
    }

    coverage {
        includedModules =
            setOf(
                "stream-agents-android-core",
                "stream-agents-android-ui",
                "stream-agents-android-voice",
                "stream-agents-android-voice-webrtc",
                "stream-agents-android-voice-piccolo",
                "stream-agents-android-openui",
                "stream-agents-android-a2ui",
            )
    }

    publishing {
        description = "Stream Agents official Android SDK"
    }
}

detekt {
    autoCorrect = true
    toolVersion = "1.23.8"
    config.setFrom(file("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
}

apiValidation {
    ignoredProjects +=
        listOf(
            "stream-agents-android-sample",
            "stream-agents-android-demo-sample",
            "stream-agents-android-default-sample",
            "stream-agents-android-lix-sample",
            "stream-agents-android-metrics",
        )
    ignoredPackages +=
        listOf(
            "io.getstream.agents.android.ui.internal",
            // The transports with their generated protos, the camera and the call service.
            "io.getstream.agents.android.voice.internal",
        )
}
