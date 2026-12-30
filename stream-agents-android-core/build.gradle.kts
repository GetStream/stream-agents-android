plugins {
    alias(libs.plugins.stream.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.getstream.agents.android.core"
    compileSdk = libs.versions.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
    }
    testOptions {
        unitTests.all { test ->
            test.useJUnitPlatform()
            // Pointing the live tests at a router is a different test run, not an up-to-date one.
            test.inputs.property("live", providers.environmentVariable("VISION_AGENTS_URL").orElse(""))
            // A socket bug otherwise hangs the build instead of failing it.
            test.systemProperty("junit.jupiter.execution.timeout.default", "60s")
            // The router's spec and socket sources, copied from GetStream/Agents (spec/SOURCE).
            val spec = rootProject.layout.projectDirectory.dir("spec")
            test.inputs.dir(spec).withPropertyName("agentsSpec").withPathSensitivity(PathSensitivity.RELATIVE)
            test.systemProperty("agents.spec", spec.asFile.absolutePath)
        }
    }
}

/**
 * Writes the release this build is, which the SDK names itself with in X-Stream-Client, as an
 * internal constant: AGP's BuildConfig would be a public class, and so part of the SDK's API. It
 * reads `version` from gradle.properties, which the release workflow bumps.
 */
abstract class SdkVersion : DefaultTask() {
    @get:Input abstract val version: Property<String>

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun write() {
        val dir = output.get().dir("io/getstream/agents/android/core").asFile
        dir.mkdirs()
        dir.resolve("SdkVersion.kt").writeText(
            "package io.getstream.agents.android.core\n\n" +
                "/** This SDK's release. */\n" +
                "internal const val SDK_VERSION: String = \"${version.get()}\"\n",
        )
    }
}

val sdkVersion = tasks.register<SdkVersion>("sdkVersion") {
    version = project.version.toString()
}

androidComponents {
    onVariants { variant ->
        variant.sources.java?.addGeneratedSourceDirectory(sdkVersion, SdkVersion::output)
    }
}

kotlin {
    explicitApi()
    compilerOptions {
        // kotlin.time.Instant and Clock are stable from Kotlin 2.3; on 2.2 they need this.
        optIn.add("kotlin.time.ExperimentalTime")
        // Stream's Android core marks what this SDK uses of it internal to Stream's SDKs.
        optIn.add("io.getstream.android.core.annotations.StreamInternalApi")
    }
}

dependencies {
    api(libs.coroutines.core)
    api(libs.serialization.json)
    api(libs.okhttp)
    // ProcessLifecycleOwner, which Stream's Android core brings only at runtime.
    implementation(libs.lifecycle.process)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    // Stream Chat's socket. Never `api`: none of its types is part of this SDK's API.
    implementation(libs.stream.android.core)
    implementation(libs.stream.android.core.annotations)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.org.json)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.ktor.server.cio)
    testImplementation(libs.ktor.server.websockets)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.robolectric)
    testImplementation(libs.junit4)
    testRuntimeOnly(libs.junit.vintage.engine)
}
