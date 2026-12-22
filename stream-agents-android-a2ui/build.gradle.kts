plugins {
    alias(libs.plugins.stream.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.getstream.agents.android.a2ui"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            test.useJUnitPlatform()
        }
    }
}

kotlin {
    explicitApi()
    compilerOptions {
        // copy() keeps the visibility of a data class's constructor.
        freeCompilerArgs.add("-Xconsistent-data-class-copy-visibility")
        // Images and Markdown draw with the shared loaders of :ui.
        optIn.add("io.getstream.agents.android.core.InternalAgentsApi")
    }
}

dependencies {
    // The generative UI host (AIUIHost, AIUIRenderer, ...) this module plugs its renderer into.
    api(project(":stream-agents-android-ui"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material.icons)
    implementation(libs.markdown.renderer)
    implementation(libs.markdown.renderer.m3)
    // Agent-written patterns match in linear time, which java.util.regex can't promise.
    implementation(libs.re2j)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.coroutines.test)
    // The JVM implementation of org.json, which android.jar only stubs in unit tests.
    testImplementation(libs.org.json)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4)
    // Declares the ComponentActivity the Compose test rule starts.
    testImplementation(libs.compose.ui.test.manifest)
    testRuntimeOnly(libs.junit.vintage.engine)
}
