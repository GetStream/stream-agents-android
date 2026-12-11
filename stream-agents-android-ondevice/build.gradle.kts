plugins {
    alias(libs.plugins.stream.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.getstream.agents.android.ondevice"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        // ML Kit's GenAI APIs need Android 8.0. Only this module raises minSdk; the others stay on 24.
        minSdk = libs.versions.onDeviceMinSdk.get().toInt()
    }
    testOptions {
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
    }
}

dependencies {
    // Flow is part of this module's API.
    api(libs.coroutines.core)
    // Gemini Nano through AICore. Only this module brings ML Kit.
    implementation(libs.mlkit.genai.prompt)

    testImplementation(libs.kotlin.test)
}
