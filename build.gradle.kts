import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.ktlint)
}

// The format of all Kotlin code. The rules are in .editorconfig, and `node tools/format.mjs` fixes what can be fixed by
// itself. One task looks at every file, because the plugin misses the folders that a module adds to a source set.
ktlint {
    version = libs.versions.ktlint
    kotlinScriptAdditionalPaths {
        include(
            fileTree(rootDir) {
                include("**/*.kt", "**/*.kts")
                exclude("**/build/**", "**/node_modules/**", ".claude/**", ".gradle/**")
            },
        )
    }
}

/**
 * Writes the licenses of every library in an app to its assets, from the app's real dependencies. A library
 * needs a file in licenses/ unless it is only under Apache-2.0, so a new license always stops the build here
 * until somebody has looked at it.
 */
abstract class ThirdPartyNotices : DefaultTask() {
    /** As group:name:version. */
    @get:Input
    abstract val libraries: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val poms: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val packages: ConfigurableFileCollection

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val texts: DirectoryProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    private val rule = "\n\n${"=".repeat(80)}\n"

    @TaskAction
    fun write() {
        val files = poms.files.associateBy { it.name }
        val own =
            texts.get().asFile.listFiles { file -> file.extension == "txt" }!!.associateBy {
                it.name.removeSuffix(".txt")
            }
        val ours = sortedMapOf<String, MutableList<String>>()
        val apache = mutableListOf<String>()
        for (library in libraries.get()) {
            val (group, name, version) = library.split(":")
            val declared = Regex("<license>.*?</license>", RegexOption.DOT_MATCHES_ALL)
                .findAll(files["$name-$version.pom"]?.readText().orEmpty()).map { it.value }.toList()
            when {
                group in own -> ours.getOrPut(group) { mutableListOf() } += library
                declared.isNotEmpty() && declared.all { Regex("(?i)apache[^<]*2\\.0").containsMatchIn(it) } ->
                    apache += library
                else -> throw GradleException(
                    "$library doesn't say that it is under Apache-2.0. Check its license, and put the text in licenses/$group.txt.\n$declared",
                )
            }
        }
        val folder = output.get().dir("licenses").asFile
        folder.deleteRecursively()
        folder.mkdirs()
        folder.resolve("third-party.txt").writeText(
            buildString {
                append("Libraries in this app\n\nUnder the Apache License 2.0:\n\n")
                apache.forEach { append("- $it\n") }
                append(rule + "Apache License 2.0\n\n" + own.getValue("Apache-2.0").readText())
                for ((group, used) in ours) append(
                    rule + used.joinToString("\n") + "\n\n" + own.getValue(group).readText(),
                )
            },
        )
        // Some libraries bring notices for code inside them. Android leaves those files out of the app.
        val notice = Regex("(META-INF/)?(LICENSE|NOTICE|THIRD_PARTY_NOTICE)(\\.txt|\\.md)?")
        for (file in packages.files.sorted()) ZipFile(file).use { zip ->
            val found = zip.entries().toList().filter { notice.matches(it.name) }.sortedBy { it.name }
            if (found.isNotEmpty()) folder.resolve("${file.nameWithoutExtension}.txt").writeText(
                found.joinToString(rule) { zip.getInputStream(it).reader().readText() },
            )
        }
    }
}

subprojects {
    plugins.withId("com.android.application") {
        extensions.getByType<ApplicationAndroidComponentsExtension>().onVariants { variant ->
            val name = variant.name.replaceFirstChar(Char::uppercase)
            val used = variant.runtimeConfiguration.incoming.artifactView {
                componentFilter { it is ModuleComponentIdentifier }
            }.artifacts
            val ids =
                used.resolvedArtifacts.map { all ->
                    all.map { it.id.componentIdentifier.displayName }.distinct().sorted()
                }
            val task = tasks.register<ThirdPartyNotices>("write${name}ThirdPartyNotices") {
                libraries = ids
                packages.from(used.artifactFiles)
                poms.from(
                    ids.map { all ->
                        configurations.detachedConfiguration(*all.map { dependencies.create("$it@pom") }.toTypedArray())
                            .apply { isTransitive = false }
                    },
                )
                texts = rootProject.layout.projectDirectory.dir("licenses")
            }
            variant.sources.assets?.addGeneratedSourceDirectory(task, ThirdPartyNotices::output)
        }
    }
}
