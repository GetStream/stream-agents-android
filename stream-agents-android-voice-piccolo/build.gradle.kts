import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    alias(libs.plugins.stream.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.getstream.agents.android.voice.piccolo"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        minSdk = libs.versions.minSdk.get().toInt()
    }
    // The fakes of the voice module's own tests.
    sourceSets.getByName("test") { kotlin.srcDir("../stream-agents-android-voice/src/testShared/kotlin") }
    testOptions {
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
}

// The tests run whole voice sessions on this transport, on a device they fake: that is internal to
// the voice module.
tasks.withType<KotlinCompile>().configureEach {
    if (name.endsWith("UnitTestKotlin")) {
        friendPaths.from(libraries.filter { "/stream-agents-android-voice/build/" in it.invariantSeparatorsPath })
    }
}

// The Android plugin's documentation tool can't read Piccolo's Java 17 classes and fails the publish,
// so this module's javadoc jar is empty. Its public API is the voice module's.
tasks.configureEach {
    if (name == "javaDocReleaseGeneration") enabled = false
}

dependencies {
    api(project(":stream-agents-android-voice"))
    // Never `api`: no Piccolo type is part of this SDK's API.
    implementation(libs.piccolo)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.org.json)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.ktor.server.cio)
    testImplementation(libs.ktor.server.websockets)
}
