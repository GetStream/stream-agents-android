import java.util.Properties

plugins {
    alias(libs.plugins.stream.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun setting(name: String, environment: String, default: String): String =
    local.getProperty(name) ?: providers.environmentVariable(environment).orNull ?: default

android {
    namespace = "io.getstream.agents.android.lix"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        applicationId = "io.getstream.agents.android.lix"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"

        buildConfigField("String", "STREAM_API_KEY", "\"${setting("stream.apiKey", "STREAM_API_KEY", "")}\"")
        buildConfigField("String", "STREAM_USER_ID", "\"${setting("stream.userId", "STREAM_USER_ID", "hendricks")}\"")
        buildConfigField("String", "STREAM_USER_TOKEN", "\"${setting("stream.userToken", "STREAM_USER_TOKEN", "")}\"")
        buildConfigField("String", "STREAM_AGENT_ID", "\"${setting("stream.agentId", "STREAM_AGENT_ID", "lix")}\"")
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
}

kotlin {
    compilerOptions {
        // kotlin.time.Instant, as the SDK's timestamps are, is stable from Kotlin 2.3.
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

dependencies {
    implementation(project(":stream-agents-android-ui"))
    implementation(project(":stream-agents-android-voice"))
    implementation(project(":stream-agents-android-voice-webrtc"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    debugImplementation(libs.compose.ui.tooling)
}
