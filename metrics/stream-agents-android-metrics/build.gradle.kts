plugins {
    alias(libs.plugins.stream.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Measures what each SDK module adds to an app's release APK: for every module, a "stream" flavor
// that calls the module's main entry points and a "baseline" flavor that doesn't, both shrunk by
// R8. The size workflows report the difference between the two APKs.
val sdkModules =
    listOf(
        "stream-agents-android-core",
        "stream-agents-android-ui",
        "stream-agents-android-voice",
        "stream-agents-android-openui",
        "stream-agents-android-a2ui",
    )

android {
    namespace = "io.getstream.agents.android.metrics"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // What a phone downloads from the Play Store: one ABI, not every native library.
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release {
            // Without R8 the APK would carry every class of every dependency, used or not.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("debug")
        }
    }

    flavorDimensions += "sdk"

    productFlavors {
        sdkModules.forEach { module ->
            create("$module-baseline") { dimension = "sdk" }
            create("$module-stream") { dimension = "sdk" }
        }
    }
}

dependencies {
    implementation(libs.androidx.activity)
    // Lets the Compose compiler plugin run in the baseline flavors, which have no Compose; nothing
    // of it is packaged.
    compileOnly(platform(libs.compose.bom))
    compileOnly(libs.compose.runtime)

    sdkModules.forEach { module -> "$module-streamImplementation"(project(":$module")) }
}
