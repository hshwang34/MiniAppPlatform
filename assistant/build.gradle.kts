import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

/** The companion app: internet, microphone and the assistant panel. It holds no saved mini-app data. */
android {
    namespace = "dev.miniapp.assistant"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "dev.miniapp.assistant"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/**
 * Takes the colors and the font from docs/design, so that both apps look alike. The platform has a fuller
 * version of this in its own build. Sharing one would be better.
 */
abstract class GenerateLook : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val tokens: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val font: RegularFileProperty

    @get:OutputDirectory
    abstract val kotlin: DirectoryProperty

    @get:OutputDirectory
    abstract val resources: DirectoryProperty

    @TaskAction
    fun generate() {
        val all = JsonSlurper().parse(tokens.get().asFile) as Map<*, *>
        val colors = (all["color"] as Map<*, *>).filterKeys { !(it as String).startsWith("$") }
        fun palette(name: String, mode: String) = colors.entries.joinToString("\n", "internal val $name = Look(\n", "\n)\n") {
            "    ${it.key} = Color(0xFF${((it.value as Map<*, *>)[mode] as String).removePrefix("#")}),"
        }
        kotlin.get().file("Look.kt").asFile.writeText(
            listOf(
                "// Generated from docs/design/tokens.json. Do not edit.\npackage dev.miniapp.assistant\n",
                "import androidx.compose.ui.graphics.Color\n",
                colors.keys.joinToString("\n", "internal data class Look(\n", "\n)\n") { "    val $it: Color," },
                palette("LightLook", "light"),
                palette("DarkLook", "dark"),
            ).joinToString("\n"),
        )
        val folder = resources.get().dir("font").asFile.apply { mkdirs() }
        font.get().asFile.copyTo(folder.resolve("instrument_sans.ttf"), overwrite = true)
    }
}

val generateLook = tasks.register<GenerateLook>("generateLook") {
    tokens = rootProject.file("docs/design/tokens.json")
    font = rootProject.file("app/src/main/res/font/instrument_sans.ttf")
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin!!.addGeneratedSourceDirectory(generateLook, GenerateLook::kotlin)
        variant.sources.res!!.addGeneratedSourceDirectory(generateLook, GenerateLook::resources)
    }
}

dependencies {
    implementation(project(":assistant:door"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.livekit.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
