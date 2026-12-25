plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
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
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["platform"] = "dev.miniapp.platform"
    }
    buildTypes {
        // Only for the test that goes through both apps. It knows only the platform's test build, so the real
        // library is never touched.
        create("isolation") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".isolation"
            manifestPlaceholders["platform"] = "dev.miniapp.platform.isolation"
            matchingFallbacks += "debug"
        }
    }
    testBuildType = "isolation"
    // So that a test build can talk to the agent on the computer, as a debug build can. Hand tests then never need the real app.
    sourceSets["isolation"].res.srcDir("src/debug/res")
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

    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

/** Signs the test apps with your own development key, which the platform's test build trusts. */
abstract class PackTestApps @Inject constructor(private val processes: ExecOperations) : DefaultTask() {
    @get:Internal
    abstract val script: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun pack() {
        processes.exec { commandLine("node", script.get().asFile.path, output.get().asFile.path) }
    }
}

val packTestApps = tasks.register<PackTestApps>("packTestApps") {
    script = layout.projectDirectory.file("src/androidTest/packages.mjs")
    // Every run needs new apps.
    outputs.upToDateWhen { false }
}

androidComponents {
    // Android makes unit tests only for the test build, which holds no web client. The tests of the web client need
    // the debug build, so that `./gradlew test` runs them as well.
    beforeVariants(selector().withBuildType("debug")) { variant ->
        val unitTests = variant.hostTests[com.android.build.api.variant.HostTestBuilder.UNIT_TEST_TYPE]
        checkNotNull(unitTests) { "The debug build has no unit tests, so the web client would go untested." }.enable = true
    }
    onVariants(selector().withBuildType("isolation")) { variant ->
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(packTestApps, PackTestApps::output)
    }
}
