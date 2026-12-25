package dev.miniapp.platform.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A picture on a tile must never show something that isn't so any more. */
class LastScreensTest {
    @get:Rule val folder = TemporaryFolder()
    private val screens by lazy { LastScreens(folder.root) }

    private suspend fun keep(app: String, at: Long, words: String, dark: Boolean = false) = screens.keep(app, dark, at) { it.write(words.encodeToByteArray()) }
    private suspend fun find(app: String, changedAt: Long = 0, dark: Boolean = false) = screens.find(app, dark, changedAt)?.readText()
    private fun files() = folder.root.walk().filter(File::isFile).count()

    @Test
    fun onlyTheNewestPictureIsKept() = runTest {
        assertNull(find("a"))
        keep("a", 10, "first")
        keep("a", 20, "second")
        assertEquals("second", find("a"))
        assertEquals(1, files())
        assertEquals(2, screens.version.value)
    }

    @Test
    fun aPictureFromBeforeAChangeIsNeverShownAndGoes() = runTest {
        keep("a", 10, "light")
        keep("a", 30, "dark", dark = true)
        assertEquals("light", find("a", changedAt = 10))
        assertNull(find("a", changedAt = 11))
        assertEquals("dark", find("a", changedAt = 11, dark = true))
        assertNull(find("a", changedAt = 31))
        assertEquals("what was deleted doesn't stay in a file", 0, files())
    }

    @Test
    fun lightAndDarkNeverStandInForEachOther() = runTest {
        keep("a", 10, "light")
        assertNull(find("a", dark = true))
        keep("a", 11, "dark", dark = true)
        assertEquals("light", find("a"))
        assertEquals("dark", find("a", dark = true))
    }

    @Test
    fun picturesGoWithTheirApp() = runTest {
        keep("a", 10, "a")
        keep("b", 10, "b")
        screens.keepOnly(setOf("b"))
        assertNull(find("a"))
        assertEquals("b", find("b"))
        assertEquals(1, files())
    }

    @Test
    fun aRemovedAppGetsNoPictureAnyMore() = runTest {
        keep("a", 10, "a")
        keep("b", 10, "b")
        assertEquals(setOf("a", "b"), screens.appIds())
        screens.forget("a")
        // The screen was left just before, and its picture is only ready now.
        keep("a", 20, "late")
        assertEquals(setOf("b"), screens.appIds())
        assertNull(find("a"))
        assertEquals("b", find("b"))
        assertEquals(1, files())
    }

    @Test
    fun aPictureThatCouldNotBeWrittenLeavesTheOldOne() = runTest {
        keep("a", 10, "old")
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { screens.keep("a", false, 20) { throw IOException("Full") } } }
        assertEquals("old", find("a"))
    }
}
