import java.util.Properties

plugins {
    alias(libs.plugins.stream.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// The Stream key and the addresses stay out of the source: local.properties, which git
// ignores, or the environment, as CI has neither.
val local = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

fun setting(name: String, environment: String, default: String): String =
    local.getProperty(name) ?: providers.environmentVariable(environment).orNull ?: default

android {
    namespace = "io.getstream.agents.androidassistant"
    compileSdk = libs.versions.sampleCompileSdk.get().toInt()
    defaultConfig {
        applicationId = "io.getstream.visionagents.androidassistant"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"

        // localhost is the phone's own, which `adb reverse tcp:8080 tcp:8080` and
        // `adb reverse tcp:8098 tcp:8098` hand on to the Mac's, on a device and an emulator alike.
        buildConfigField("String", "ROUTER_URL", "\"${setting("assistant.routerUrl", "ASSISTANT_ROUTER_URL", "http://localhost:8080")}\"")
        buildConfigField("String", "BACKEND_URL", "\"${setting("assistant.backendUrl", "ASSISTANT_BACKEND_URL", "http://localhost:8098")}\"")
        buildConfigField("String", "STREAM_API_KEY", "\"${setting("assistant.streamApiKey", "STREAM_API_KEY", "")}\"")
    }
    // How a voice call's audio travels: an app ships one transport.
    flavorDimensions += "voice"
    productFlavors {
        create("webrtc") {
            dimension = "voice"
            isDefault = true
        }
        create("piccolo") { dimension = "voice" }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }
}

kotlin {
    compilerOptions {
        // kotlin.time.Instant, as the SDK's timestamps are, is stable from Kotlin 2.3.
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

dependencies {
    implementation(project(":stream-agents-android-core"))
    implementation(project(":stream-agents-android-voice"))
    "webrtcImplementation"(project(":stream-agents-android-voice-webrtc"))
    "piccoloImplementation"(project(":stream-agents-android-voice-piccolo"))
    implementation(project(":stream-agents-android-ui"))
    implementation(project(":stream-agents-android-openui"))
    implementation(project(":stream-agents-android-a2ui"))
    implementation(libs.okhttp)
    // The connector sign-in opens in an Auth Tab, or a Custom Tab where the browser has none.
    implementation(libs.browser)
    // The trip map, on OpenStreetMap's data, which needs no key.
    implementation(libs.maplibre)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.org.json)
}
