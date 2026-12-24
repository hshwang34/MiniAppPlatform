package dev.miniapp.platform.data

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiskAppFilesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun onlyTheFilesOfInstalledAppsStay() = runTest {
        for (path in listOf("a/r1/index.html", "a/r2.draft/index.html", "b/r1/index.html", "b/r1/assets/app.js")) {
            File(folder.root, path).apply { parentFile!!.mkdirs() }.writeText(path)
        }
        DiskAppFiles(folder.root).keepOnly(setOf("b", "not written yet"))
        val left = folder.root.walk().filter(File::isFile).map { it.relativeTo(folder.root).path }.toSet()
        assertEquals(setOf("b/r1/index.html", "b/r1/assets/app.js"), left)
        assertEquals(listOf("b"), folder.root.list()!!.toList())
    }
}
