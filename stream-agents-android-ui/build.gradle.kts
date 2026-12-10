plugins {
    alias(libs.plugins.stream.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.getstream.agents.android.ui"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        // Compose runtime traces and logs through android.os stubs in JVM tests.
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.useJUnitPlatform()
            // A socket bug otherwise hangs the build instead of failing it.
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
    implementation(libs.exifinterface)
    implementation(libs.markdown)
    implementation(libs.markdown.renderer)
    implementation(libs.markdown.renderer.m3)
    implementation(libs.markdown.renderer.code)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.org.json)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.ktor.server.cio)
    testImplementation(libs.ktor.server.websockets)
    // The generative UI host tests are JUnit 4, run on the JUnit Platform through the vintage engine.
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    // Declares the ComponentActivity the Compose test rule starts.
    testImplementation(libs.compose.ui.test.manifest)
    testRuntimeOnly(libs.junit.vintage.engine)
}
