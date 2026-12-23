package dev.miniapp.studio

import dev.miniapp.core.PackageReader
import dev.miniapp.studio.connection.ScriptedBuilder
import java.io.File
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

class PracticePackageTest {
    @Test
    fun `the platform accepts every practice package`() {
        val key = File(System.getProperty("studio.key")!!)
        assumeTrue("Make a key first: node tools/keygen.mjs", key.exists())
        val reader = PackageReader(listOf(Base64.getMimeDecoder().decode(key.readText())))
        for (version in 1..ScriptedBuilder.MAX_VERSIONS) {
            val file = File(System.getProperty("studio.packages")!!, "practice-$version.miniapp")
            val manifest = file.inputStream().use(reader::read).manifest
            assertEquals(ScriptedBuilder.APP_ID, manifest.id)
            assertEquals(ScriptedBuilder.APP_NAME, manifest.name)
            assertEquals(version, manifest.versionCode)
        }
    }
}
