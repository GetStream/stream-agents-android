plugins {
    alias(libs.plugins.stream.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Measures what each SDK module adds on top of the module it builds on, in an app's release APK:
// for every module, a "stream" flavor that calls the module's main entry points and a "baseline"
// flavor that calls only those of its base, both shrunk by R8. Core's and the on-device module's base
// is an empty app. The size workflows report the difference between the two APKs.
val bases =
    mapOf(
        "core" to emptyList<String>(),
        "ui" to listOf("core"),
        "voice" to listOf("core"),
        "openui" to listOf("core", "ui"),
        "a2ui" to listOf("core", "ui"),
        "ondevice" to emptyList(),
    )
val sdkModules = bases.keys.map { "stream-agents-android-$it" }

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
        // The on-device module needs Android 8.0 for ML Kit's GenAI APIs; its baseline matches it.
        listOf("baseline", "stream").forEach { flavor ->
            getByName("stream-agents-android-ondevice-$flavor") {
                minSdk = libs.versions.onDeviceMinSdk.get().toInt()
            }
        }
    }

    // The code that uses each module, shared by the flavors that use it.
    sourceSets {
        bases.forEach { (module, base) ->
            getByName("stream-agents-android-$module-baseline") {
                base.forEach { java.srcDir("src/usage/$it/kotlin") }
            }
            getByName("stream-agents-android-$module-stream") {
                (base + module).forEach { java.srcDir("src/usage/$it/kotlin") }
            }
        }
    }
}

dependencies {
    implementation(libs.androidx.activity)
    // Lets the Compose compiler plugin run in the baseline flavors, which have no Compose; nothing
    // of it is packaged.
    compileOnly(platform(libs.compose.bom))
    compileOnly(libs.compose.runtime)

    bases.forEach { (module, base) ->
        "stream-agents-android-$module-streamImplementation"(project(":stream-agents-android-$module"))
        base.lastOrNull()?.let {
            "stream-agents-android-$module-baselineImplementation"(project(":stream-agents-android-$it"))
        }
    }
}
