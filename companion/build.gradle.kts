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
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":assistant"))
    implementation(project(":assistant:door"))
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
    onVariants(selector().withBuildType("isolation")) { variant ->
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(packTestApps, PackTestApps::output)
    }
}
