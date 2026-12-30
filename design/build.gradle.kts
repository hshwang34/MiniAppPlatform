plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

/** The Blue pencil look, shared by the offline and the online part. It holds no logic of either. */
android {
    namespace = "dev.miniapp.design"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"
    defaultConfig { minSdk = 31 }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
        values.entries.joinToString("\n", "object $name {\n", "\n}\n") { (key, value) ->
            "    const val ${key.replace(Regex("[A-Z]"), "_$0").uppercase()} = $value"
        }

    @TaskAction
    fun generate() {
        val all = groovy.json.JsonSlurper().parse(tokens.get().asFile).group()
        val colors = all["color"].group().mapValues { it.value.group() }
        fun hex(color: Map<String, Any>, mode: String) = (color.getValue(mode) as String).removePrefix("#")
        fun palette(name: String, mode: String) = colors.entries.joinToString(
            "\n",
            "val $name = PlatformColors(\n",
            "\n)\n",
        ) { (key, color) -> "    $key = Color(0xFF${hex(color, mode)})," }
        val motion = all["motion"].group().filterValues { it is Map<*, *> }.mapValues { it.value.group() }
        val type = all["font"].group().filterKeys { it != "family" }.mapValues { it.value.group() }
        val code = listOf(
            "// Generated from docs/design/tokens.json. Do not edit.\npackage dev.miniapp.design\n",
            "import androidx.compose.ui.graphics.Color\n",
            colors.keys.joinToString("\n", "data class PlatformColors(\n", "\n)\n") { "    val $it: Color," },
            palette("LightColors", "light"),
            palette("DarkColors", "dark"),
            "class TypeToken(\n    val size: Double, val line: Double, val weight: Int, val tracking: Double," +
                " val width: Float,\n)\n",
            type.entries.joinToString("\n", "object TypeTokens {\n", "\n}\n") { (key, t) ->
                fun number(name: String) = "${(t.getValue(name) as Number).toDouble()}"
                "    val $key = TypeToken(${number("size")}, ${number("line")}, ${t["weight"]}, " +
                    "${number("tracking")}, ${number("width")}f)"
            },
            constants("Space", all["space"].group()),
            constants("Radius", all["radius"].group()),
            constants("Size", all["size"].group()),
            constants("MotionMillis", motion.mapValues { it.value.getValue("ms") }),
        ).joinToString("\n")
        val folder = kotlin.get().dir("dev/miniapp/design").asFile.apply { mkdirs() }
        folder.resolve("DesignTokens.kt").writeText(code)
        for ((name, mode) in listOf("values" to "light", "values-night" to "dark")) {
            val board = hex(colors.getValue("board"), mode)
            resources.get().dir(name).asFile.apply { mkdirs() }.resolve("design_tokens.xml")
                .writeText("<resources><color name=\"board\">#$board</color></resources>\n")
        }
    }
}

val generateDesignTokens = tasks.register<GenerateDesignTokens>("generateDesignTokens") {
    tokens = rootProject.layout.projectDirectory.file("docs/design/tokens.json")
}

androidComponents {
    onVariants { variant ->
        variant.sources.kotlin!!.addGeneratedSourceDirectory(generateDesignTokens, GenerateDesignTokens::kotlin)
        variant.sources.res!!.addGeneratedSourceDirectory(generateDesignTokens, GenerateDesignTokens::resources)
    }
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.material3)
}
