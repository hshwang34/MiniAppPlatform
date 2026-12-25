plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

/**
 * Public keys whose packages the app installs: the project's development key, and your own if you made
 * one with tools/keygen.mjs. A release build trusts neither, because no release key exists yet.
 */
fun developmentKeys(): String = listOf("keys/dev-signing.pub", ".keys/dev-signing.pub")
    .map(rootProject::file).filter { it.exists() }.map { it.readText().trim() }.distinct().joinToString(",")

android {
    namespace = "dev.miniapp.platform"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.miniapp.platform"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["companion"] = "dev.miniapp.companion"
    }
    buildTypes {
        release { buildConfigField("String", "TRUSTED_KEYS", "\"\"") }
        debug { buildConfigField("String", "TRUSTED_KEYS", "\"${developmentKeys()}\"") }
        // Used only by instrumentation tests. See src/isolation/AndroidManifest.xml.
        create("isolation") {
            initWith(getByName("debug"))
            // Installs beside the real app and never in place of it.
            applicationIdSuffix = ".isolation"
            manifestPlaceholders["companion"] = "dev.miniapp.companion.isolation"
            matchingFallbacks += "debug"
        }
    }
    testBuildType = "isolation"

    // What the builds that people get share, and the test build replaces: which catalog the app is wired with.
    sourceSets {
        getByName("debug").kotlin.directories.add("src/shipped/kotlin")
        getByName("release").kotlin.directories.add("src/shipped/kotlin")
        // The database of every earlier version, as Room wrote it down. The migration test builds an old one from it.
        getByName("androidTest").assets.directories.add("schemas")
    }

    // The assistant writes to Android's log when something breaks, and there is none in a unit test.
    testOptions.unitTests.isReturnDefaultValues = true
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        // The assistant's model runs only on 64-bit phones. This half of its library would do nothing on others.
        jniLibs.excludes += "lib/armeabi-v7a/libLiteRt.so"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/** Fails if the app, or a library it uses, asks for internet access. Mini-app isolation depends on it. */
abstract class CheckNoInternet : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun check() {
        if ("android.permission.INTERNET" in manifest.get().asFile.readText()) {
            throw GradleException("The merged manifest asks for INTERNET, so mini-apps could reach the network.")
        }
    }
}

/**
 * Fails if the app, or a library it uses, asks for more of the phone's position than the location block may ever
 * give: precise, or while the app is closed. One grant from Android covers every mini-app. For every build, also the
 * one for tests.
 */
abstract class CheckLocationIsApproximate : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @TaskAction
    fun check() {
        val merged = manifest.get().asFile.readText()
        for (more in listOf("ACCESS_FINE_LOCATION", "ACCESS_BACKGROUND_LOCATION")) {
            if ("android.permission.$more" in merged) {
                throw GradleException("The merged manifest asks for $more. Location is approximate, and only while the app is open.")
            }
        }
    }
}

/** Puts the built Quick Log next to the fixtures in the test APK. */
abstract class CopyQuickLog : DefaultTask() {
    @get:Internal
    abstract val source: DirectoryProperty

    @get:InputFiles
    val inputs: FileTree get() = source.asFileTree.matching {
        include("manifest.json", "dist/**")
    }

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        if (!source.file("dist/index.html").get().asFile.exists()) {
            throw GradleException("Build Quick Log first: cd miniapps/quick-log && npm ci && npm run build")
        }
        files.sync {
            into(output.dir("quick-log"))
            from(source.file("manifest.json"))
            from(source.dir("dist")) { into("web") }
        }
    }
}
/** Puts the packages in gallery/ into the app, with their pictures, for the Playground. There may be none. */
abstract class CopyGallery : DefaultTask() {
    @get:Internal
    abstract val source: DirectoryProperty

    @get:InputFiles
    val inputs: FileTree get() = source.asFileTree.matching { include("*.miniapp", "*.png", "words.json", "taglines.json") }

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun copy() {
        files.sync {
            into(output.dir("gallery"))
            from(inputs)
        }
    }
}
val copyGallery = tasks.register<CopyGallery>("copyGallery") {
    source = rootProject.layout.projectDirectory.dir("gallery")
}

val copyQuickLog = tasks.register<CopyQuickLog>("copyQuickLog") {
    source = rootProject.layout.projectDirectory.dir("miniapps/quick-log")
}

androidComponents {
    onVariants(selector().withBuildType("isolation")) { variant ->
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(copyQuickLog, CopyQuickLog::output)
    }
    onVariants(selector().all()) { variant ->
        // A release build trusts no key yet, so it could not show any of them.
        if (variant.buildType != "release") variant.sources.assets?.addGeneratedSourceDirectory(copyGallery, CopyGallery::output)
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val approximate = tasks.register<CheckLocationIsApproximate>("check${name}LocationIsApproximate") {
            manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        }
        // Every way to an installable file goes through one of these.
        val producers = setOf(
            "package$name", "assemble$name", "install$name", "package${name}Bundle", "bundle$name",
            "package${name}UniversalApk",
        )
        tasks.matching { it.name in producers }.configureEach { dependsOn(approximate) }
        if (variant.buildType == "isolation") return@onVariants
        val check = tasks.register<CheckNoInternet>("check${name}HasNoInternet") {
            manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
            // Whoever checks the one checks the other: the gate and CI call this task by name.
            dependsOn(approximate)
        }
        tasks.matching { it.name in producers }.configureEach { dependsOn(check) }
    }
}

room3 { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(project(":assistant:door"))
    implementation(project(":core"))
    implementation(project(":design"))
    implementation(project(":phone-agent:android"))
    implementation(project(":screens"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.hilt.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.androidx.webkit)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.hilt.android)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.tink.android)
    ksp(libs.androidx.room.compiler)
    ksp(libs.hilt.compiler)

    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.tink.jvm)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(testFixtures(project(":core")))
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
