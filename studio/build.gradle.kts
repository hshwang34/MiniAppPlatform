import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    // Compose writes to Android's trace and log while it runs. In a unit test those calls do nothing.
    testOptions.unitTests.isReturnDefaultValues = true

    namespace = "dev.miniapp.studio"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        minSdk = 31
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    // Stand-ins that both kinds of tests use.
    for (tests in listOf("test", "androidTest")) {
        sourceSets.getByName(tests).kotlin.directories += "src/sharedTest/kotlin"
    }
    // Android has its own TLS, so pairing with the real connection is tested on it too.
    sourceSets.getByName("androidTest").kotlin.directories += "http/src/sharedTest/kotlin"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

/**
 * Signs the practice package that the scripted builder hands out, with your own development key. Without a
 * key there is no package, and the scripted builder says so. The format is that of tools/package.mjs.
 */
abstract class SignPracticePackages : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val source: DirectoryProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val key: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun sign() {
        val folder = output.get().asFile
        folder.deleteRecursively()
        folder.mkdirs()
        val pem = key.files.singleOrNull { it.exists() }?.readText() ?: return
        val bytes = Base64.getMimeDecoder().decode(pem.lines().filter { "-----" !in it }.joinToString(""))
        val privateKey = KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(bytes))
        val web = source.get().dir("web").asFile
        for (version in 1..5) {
            // Version 2 brings the note, as if the person had asked for it.
            val manifest = source.get().file(if (version == 1) "manifest-1.json" else "manifest-2.json").asFile
            val files = sortedMapOf(
                "manifest.json" to manifest.readText()
                    .replace("@VERSION@", "$version").replace("\"versionCode\": 0", "\"versionCode\": $version")
                    .toByteArray(),
            )
            web.walk().filter { it.isFile }.forEach {
                files["web/" + it.relativeTo(web).invariantSeparatorsPath] =
                    it.readText().replace("@VERSION@", "$version").toByteArray()
            }
            val hashes = files.entries.joinToString(",", """{"files":{""", "}}") { (path, content) ->
                val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
                """"$path":"$hash""""
            }.toByteArray()
            val signature = Signature.getInstance("Ed25519").run {
                initSign(privateKey)
                update("miniapp-package-v1\n".toByteArray() + hashes)
                sign()
            }
            ZipOutputStream(folder.resolve("practice-$version.miniapp").outputStream()).use { zip ->
                for ((path, content) in files + mapOf("hashes.json" to hashes, "hashes.sig" to signature)) {
                    zip.putNextEntry(ZipEntry(path).apply { time = 946_684_800_000 })
                    zip.write(content)
                }
            }
        }
    }
}

val signPracticePackages = tasks.register<SignPracticePackages>("signPracticePackages") {
    source = layout.projectDirectory.dir("practice")
    key.from(rootProject.file(".keys/dev-signing.key"))
}

androidComponents {
    // Never in a release, which trusts no development key anyway.
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.sources.assets!!.addGeneratedSourceDirectory(signPracticePackages, SignPracticePackages::output)
    }
}

tasks.withType<Test>().configureEach {
    inputs.files(signPracticePackages).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("studio.packages", signPracticePackages.get().output.get().asFile.path)
    systemProperty("studio.key", rootProject.file(".keys/dev-signing.pub").path)
}

dependencies {
    api(project(":studio:connection"))
    implementation(project(":core"))
    implementation(project(":design"))
    // The places in the bar are part of what the online part hands over.
    api(project(":screens"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(project(":studio:http"))
    testImplementation(libs.junit)
    testImplementation(libs.tink.jvm)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(project(":studio:http"))
    androidTestImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(libs.okhttp.tls)
}
