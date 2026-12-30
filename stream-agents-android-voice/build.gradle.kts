plugins {
    alias(libs.plugins.stream.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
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
    // Fakes the tests of the transports use too.
    sourceSets.getByName("test") { kotlin.srcDir("src/testShared/kotlin") }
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

kotlin {
    explicitApi()
    compilerOptions {
        // kotlin.time.Instant and Clock are stable from Kotlin 2.3; on 2.2 they need this.
        optIn.add("kotlin.time.ExperimentalTime")
    }
}

dependencies {
    api(project(":stream-agents-android-core"))
    // The design tokens and the call time the voice UI shares with the chat. Never `api`: no ui
    // type is part of this module's API.
    implementation(project(":stream-agents-android-ui"))
    implementation(libs.audioswitch)
    // ProcessLifecycleOwner, which core already brings: this adds no artifact to an app.
    implementation(libs.lifecycle.process)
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
