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
    }
    buildTypes {
        release { buildConfigField("String", "TRUSTED_KEYS", "\"\"") }
        debug { buildConfigField("String", "TRUSTED_KEYS", "\"${developmentKeys()}\"") }
        // Used only by instrumentation tests. See src/isolation/AndroidManifest.xml.
        create("isolation") {
            initWith(getByName("debug"))
            // Installs beside the real app and never in place of it.
            applicationIdSuffix = ".isolation"
            matchingFallbacks += "debug"
        }
    }
    testBuildType = "isolation"

    // What the builds that people get share, and the test build replaces: which catalog the app is wired with.
    sourceSets {
        getByName("debug").kotlin.directories.add("src/shipped/kotlin")
        getByName("release").kotlin.directories.add("src/shipped/kotlin")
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

/**
 * Fails unless Android refuses the internet to the process that runs mini-apps, and to every other but ":online".
 * Mini-app isolation depends on it. It also names what may be in ":online", so that nothing moves there unnoticed.
 */
abstract class CheckNoInternet : DefaultTask() {
    @get:InputFile
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val mainProcess: Property<String>

    /** The classes that may run in the process with the internet. */
    @get:Input
    abstract val online: SetProperty<String>

    @TaskAction
    fun check() {
        val android = "http://schemas.android.com/apk/res/android"
        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest.get().asFile)
        fun org.w3c.dom.Element.children() =
            (0 until childNodes.length).map(childNodes::item).filterIsInstance<org.w3c.dom.Element>()
        fun org.w3c.dom.Element.named(name: String) = children().filter { it.tagName == name }
        fun org.w3c.dom.Element.android(name: String) = getAttributeNS(android, name)
        fun org.w3c.dom.Element.internet(name: String) =
            named(name).any { it.android("name") == "android.permission.INTERNET" }
        fun need(holds: Boolean, problem: String) {
            if (!holds) throw GradleException("$problem Mini-apps could reach the network. See D-096.")
        }
        // Android also reads "main:online" and ":online" as the same process.
        fun short(process: String) = process.removePrefix(mainProcess.get()).ifEmpty { "main" }

        val application = document.documentElement.named("application").single()
        need(!application.hasAttributeNS(android, "process"), "The application names a process for everything in it.")
        val processes = application.named("processes")
        need(processes.size == 1, "The merged manifest has ${processes.size} lists of processes instead of one.")
        // Android reads the list from top to bottom: a process is refused only what stands above it.
        val general = processes.single().children().takeWhile { it.tagName != "process" }
        need(
            general.any { it.tagName == "deny-permission" && it.android("name") == "android.permission.INTERNET" },
            "A process that the manifest doesn't name would get the internet.",
        )
        need(!processes.single().internet("allow-permission"), "The internet is allowed to every process.")
        val listed = processes.single().named("process").associateBy { short(it.android("process")) }
        need(
            listed.keys == setOf("main", ":online"),
            "The processes are ${listed.keys} instead of the main one and :online.",
        )
        need(!listed.getValue("main").internet("allow-permission"), "The main process is allowed the internet.")
        need(
            listed.getValue(":online").internet("allow-permission"),
            "The online process has no internet, so Studio can't work.",
        )

        val components =
            listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { application.named(it) }
        val elsewhere =
            components.filter { it.hasAttributeNS(android, "process") && short(it.android("process")) != "main" }
        need(
            elsewhere.all { short(it.android("process")) == ":online" },
            "A component runs in a process that isn't listed.",
        )
        val found = elsewhere.map { it.android("name") }.toSet()
        need(
            found == online.get(),
            "In the online process are $found, and ${online.get()} are expected. Nothing there may show a mini-app or open its data.",
        )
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
                throw GradleException(
                    "The merged manifest asks for $more. Location is approximate, and only while the app is open.",
                )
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
    val inputs: FileTree get() = source.asFileTree.matching {
        include("*.miniapp", "*.png", "words.json", "taglines.json")
    }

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

/** Signs the test apps with your own development key, which the test build trusts. */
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

val copyQuickLog = tasks.register<CopyQuickLog>("copyQuickLog") {
    source = rootProject.layout.projectDirectory.dir("miniapps/quick-log")
}

androidComponents {
    onVariants(selector().withBuildType("isolation")) { variant ->
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(copyQuickLog, CopyQuickLog::output)
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(packTestApps, PackTestApps::output)
    }
    onVariants(selector().all()) { variant ->
        // A release build trusts no key yet, so it could not show any of them.
        if (variant.buildType != "release") variant.sources.assets?.addGeneratedSourceDirectory(
            copyGallery,
            CopyGallery::output,
        )
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val approximate = tasks.register<CheckLocationIsApproximate>("check${name}LocationIsApproximate") {
            manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        }
        // Every way to an installable file goes through one of these.
        val producers = setOf(
            "package$name",
            "assemble$name",
            "install$name",
            "package${name}Bundle",
            "bundle$name",
            "package${name}UniversalApk",
        )
        tasks.matching { it.name in producers }.configureEach { dependsOn(approximate) }
        if (variant.buildType == "isolation") return@onVariants
        val check = tasks.register<CheckNoInternet>("check${name}HasNoInternet") {
            manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
            mainProcess = variant.applicationId
            online = setOf(
                "dev.miniapp.companion.StudioActivity",
                "dev.miniapp.companion.connections.ConnectionsService",
            )
            // Whoever checks the one checks the other: the gate and CI call this task by name.
            dependsOn(approximate)
        }
        tasks.matching { it.name in producers }.configureEach { dependsOn(check) }
    }
}

room3 { schemaDirectory("$projectDir/schemas") }

// The database tests run on the computer. The app's SQLite is built for phones, so there they get the same version of
// the same library, built for computers.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    resolutionStrategy.dependencySubstitution {
        val sqlite = libs.androidx.sqlite.bundled.get()
        substitute(module(sqlite.module.toString())).using(module("${sqlite.module}-jvm:${sqlite.version}"))
    }
}

// These tests read files that no source set names. Without this, an old result would be used again after they change.
tasks.withType<Test>().configureEach {
    inputs.dir("schemas").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("../miniapps/quick-log/manifest.json").withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    // The panel. It runs in the main process and reaches the platform only through PanelDoor.
    implementation(project(":assistant"))
    implementation(project(":assistant:door"))
    // The online part. Only PlatformApp names anything in it, to start it in its own process.
    implementation(project(":companion"))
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
