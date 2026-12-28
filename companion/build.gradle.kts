plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

/**
 * The online part of MiniApps: what may use the internet and the microphone, in a process of its own, so that the one
 * with the mini-apps does not have to (D-096). It is only the shell. What it does is in the libraries that it holds.
 */
android {
    namespace = "dev.miniapp.companion"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"

    defaultConfig { minSdk = 31 }
    buildTypes {
        // For the app's own test build.
        create("isolation") {
            initWith(getByName("debug"))
            matchingFallbacks += "debug"
        }
    }
    testBuildType = "isolation"
    // What fetches from the internet for the platform is in every build but the test build. That one answers from
    // the stand-ins in src/isolation and holds no web client, so no test on a phone can ever go live.
    for (live in listOf("debug", "release")) sourceSets.getByName(live).kotlin.directories += "src/live/kotlin"
    // Its tests run with the debug build, see below. This fails loudly if that build ever has no tests.
    sourceSets.getByName("testDebug").kotlin.directories += "src/testLive/kotlin"
    // OkHttp's Android build writes to Android's log when it starts. In a unit test those calls do nothing.
    testOptions.unitTests.isReturnDefaultValues = true
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":assistant"))
    implementation(project(":assistant:door"))
    implementation(project(":catalog"))
    implementation(project(":design"))
    implementation(project(":screens"))
    implementation(project(":studio"))
    implementation(project(":studio:http"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    // Already here through :studio:http. Named because the connections to outside services use it themselves.
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}

androidComponents {
    // Android makes unit tests only for the test build, which holds no web client. The tests of the web client need
    // the debug build, so that `./gradlew test` runs them as well.
    beforeVariants(selector().withBuildType("debug")) { variant ->
        val unitTests = variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]
        checkNotNull(unitTests) { "The debug build has no unit tests, so the web client would go untested." }.enable = true
    }
}
