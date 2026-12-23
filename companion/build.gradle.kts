plugins {
    alias(libs.plugins.android.application)
}

/**
 * The companion app: what may use the internet and the microphone, so that the platform does not have to
 * (D-033). It is only the shell. What it does is in the libraries that it holds.
 */
android {
    namespace = "dev.miniapp.companion"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.miniapp.companion"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":assistant"))
}
