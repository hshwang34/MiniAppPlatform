plugins {
    alias(libs.plugins.android.library)
}

/** Runs the assistant's two model files on the phone. It has no internet permission and needs none. */
android {
    namespace = "dev.miniapp.phonemodel"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        minSdk = 31
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":phone-agent:harness"))
    implementation(libs.litertlm.android) {
        // Only the processor is used. The library's native code needs libLiteRt.so from litert-ynnpack, and nothing
        // from these: the graphics chip, an API of their own with a long list of vendors' libraries in its manifest,
        // and reflection, which no class of the library refers to.
        exclude("com.google.ai.edge.litert", "litert-gpu")
        exclude("com.google.ai.edge.litert", "litert-api")
        exclude("org.jetbrains.kotlin", "kotlin-reflect")
    }
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
