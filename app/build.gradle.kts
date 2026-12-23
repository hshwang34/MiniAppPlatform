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
    buildFeatures {
        compose = true
        buildConfig = true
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

/** Turns the design tokens into Kotlin and resources, so docs/design/tokens.json is their only source. */
abstract class GenerateDesignTokens : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val tokens: RegularFileProperty

    @get:OutputDirectory
    abstract val kotlin: DirectoryProperty

    @get:OutputDirectory
    abstract val resources: DirectoryProperty

    @Suppress("UNCHECKED_CAST")
    private fun Any?.group() = (this as Map<String, Any>).filterKeys { !it.startsWith("$") }

    private fun constants(name: String, values: Map<String, Any>) =
        values.entries.joinToString("\n", "internal object $name {\n", "\n}\n") { (key, value) ->
            "    const val ${key.replace(Regex("[A-Z]"), "_$0").uppercase()} = $value"
        }

    @TaskAction
    fun generate() {
        val all = groovy.json.JsonSlurper().parse(tokens.get().asFile).group()
        val colors = all["color"].group().mapValues { it.value.group() }
        fun hex(color: Map<String, Any>, mode: String) = (color.getValue(mode) as String).removePrefix("#")
        fun palette(name: String, mode: String) = colors.entries.joinToString(
            "\n", "internal val $name = PlatformColors(\n", "\n)\n",
        ) { (key, color) -> "    $key = Color(0xFF${hex(color, mode)})," }
        val motion = all["motion"].group().filterValues { it is Map<*, *> }.mapValues { it.value.group() }
        val type = all["font"].group().filterKeys { it != "family" }.mapValues { it.value.group() }
        val code = listOf(
            "// Generated from docs/design/tokens.json. Do not edit.\npackage dev.miniapp.platform.ui\n",
            "import androidx.compose.ui.graphics.Color\n",
            colors.keys.joinToString("\n", "internal data class PlatformColors(\n", "\n)\n") { "    val $it: Color," },
            palette("LightColors", "light"),
            palette("DarkColors", "dark"),
            "internal class TypeToken(\n    val size: Double, val line: Double, val weight: Int, val tracking: Double," +
                " val width: Float,\n)\n",
            type.entries.joinToString("\n", "internal object TypeTokens {\n", "\n}\n") { (key, t) ->
                fun number(name: String) = "${(t.getValue(name) as Number).toDouble()}"
                "    val $key = TypeToken(${number("size")}, ${number("line")}, ${t["weight"]}, " +
                    "${number("tracking")}, ${number("width")}f)"
            },
            constants("Space", all["space"].group()),
            constants("Radius", all["radius"].group()),
            constants("Size", all["size"].group()),
            constants("MotionMillis", motion.mapValues { it.value.getValue("ms") }),
        ).joinToString("\n")
        val folder = kotlin.get().dir("dev/miniapp/platform/ui").asFile.apply { mkdirs() }
        folder.resolve("DesignTokens.kt").writeText(code)
        for ((name, mode) in listOf("values" to "light", "values-night" to "dark")) {
            val board = hex(colors.getValue("board"), mode)
            resources.get().dir(name).asFile.apply { mkdirs() }.resolve("design_tokens.xml")
                .writeText("<resources><color name=\"board\">#$board</color></resources>\n")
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
val copyQuickLog = tasks.register<CopyQuickLog>("copyQuickLog") {
    source = rootProject.layout.projectDirectory.dir("miniapps/quick-log")
}

val generateDesignTokens = tasks.register<GenerateDesignTokens>("generateDesignTokens") {
    tokens = rootProject.layout.projectDirectory.file("docs/design/tokens.json")
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.sources.kotlin!!.addGeneratedSourceDirectory(generateDesignTokens, GenerateDesignTokens::kotlin)
        variant.sources.res!!.addGeneratedSourceDirectory(generateDesignTokens, GenerateDesignTokens::resources)
    }
    onVariants(selector().withBuildType("isolation")) { variant ->
        variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(copyQuickLog, CopyQuickLog::output)
    }
    onVariants(selector().all()) { variant ->
        if (variant.buildType == "isolation") return@onVariants
        val name = variant.name.replaceFirstChar(Char::uppercase)
        val check = tasks.register<CheckNoInternet>("check${name}HasNoInternet") {
            manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
        }
        // Every way to an installable file goes through one of these.
        val producers = setOf(
            "package$name", "assemble$name", "install$name", "package${name}Bundle", "bundle$name",
            "package${name}UniversalApk",
        )
        tasks.matching { it.name in producers }.configureEach { dependsOn(check) }
    }
}

room3 { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(project(":assistant:door"))
    implementation(project(":core"))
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
