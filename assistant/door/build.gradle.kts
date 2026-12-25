plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

/** What the platform and its companion app say to each other. Both apps contain this, and nothing else in common. */
android {
    namespace = "dev.miniapp.assistant.door"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        minSdk = 31
        buildConfigField("String", "TEST_SUFFIX", "\"\"")
    }
    buildTypes {
        // For the apps' own test builds, which are installed beside the real ones.
        create("isolation") {
            initWith(getByName("debug"))
            buildConfigField("String", "TEST_SUFFIX", "\".isolation\"")
        }
    }
    buildFeatures {
        aidl = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}
