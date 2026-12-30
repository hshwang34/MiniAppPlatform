package dev.miniapp.phonemodel

import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun modelFile(content: String) = ModelFile(
    "small.model",
    content.length.toLong(),
    MessageDigest.getInstance("SHA-256").digest(content.toByteArray()).joinToString("") { "%02x".format(it) },
)

class ModelFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val file = modelFile("the right content")
    private val files by lazy { ModelFiles(folder.root) }

    private fun refused() = assertThrows(NoModel::class.java) { files.check(file) }.state

    @Test fun `a missing file and a cut-off one are told apart`() {
        assertEquals(ModelState.MISSING, files.state(file))
        assertEquals(ModelState.MISSING, refused())
        files.path(file).writeText("the right")
        assertEquals(ModelState.DAMAGED, files.state(file))
        assertEquals(ModelState.DAMAGED, refused())
    }

    @Test fun `wrong content of the right size is found, and remembered until the file is replaced`() {
        files.path(file).writeText("the wrong content")
        assertEquals("not read yet", ModelState.READY, files.state(file))
        assertEquals(ModelState.DAMAGED, refused())
        assertEquals("also after a restart", ModelState.DAMAGED, ModelFiles(folder.root).state(file))
        files.path(file).writeText("the right content")
        files.path(file).setLastModified(5_000)
        assertEquals(ModelState.READY, files.state(file))
        assertEquals(files.path(file), files.check(file))
    }

    @Test fun `a file is read only once`() {
        files.path(file).writeText("the right content")
        files.path(file).setLastModified(5_000)
        files.check(file)
        // Only a second reading could notice this.
        files.path(file).writeText("the wrong content")
        files.path(file).setLastModified(5_000)
        assertEquals(files.path(file), ModelFiles(folder.root).check(file))
    }
}
