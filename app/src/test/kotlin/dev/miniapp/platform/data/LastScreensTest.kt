package dev.miniapp.platform.data

import java.io.File
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A picture on a tile must never show something that isn't so any more. */
class LastScreensTest {
    @get:Rule val folder = TemporaryFolder()
    private val screens by lazy { LastScreens(folder.root) }

    private suspend fun keep(app: String, at: Long, words: String, dark: Boolean = false, textSize: Int = 100) =
        screens.keep(app, dark, at, textSize) { it.write(words.encodeToByteArray()) }
    private suspend fun find(app: String, changedAt: Long = 0, dark: Boolean = false, textSize: Int = 100) =
        screens.find(app, dark, changedAt, textSize)?.file?.readText()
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
        assertNull(
            "neither the older one nor the one in the other look is shown in its place",
            find("a", changedAt = 11),
        )
        assertEquals("dark", find("a", changedAt = 11, dark = true))
        assertNull(find("a", changedAt = 31))
        assertNull(find("a", changedAt = 31, dark = true))
        assertEquals("what was deleted doesn't stay in a file", 0, files())
    }

    /** A dark picture on a light board is a black block. The tile says in words what is saved until there is one in this look. */
    @Test
    fun aPictureInTheOtherLookIsNotShownAndStaysForLater() = runTest {
        keep("a", 10, "light")
        assertNull(find("a", dark = true))
        assertEquals("it is still there for the look it was taken in", "light", find("a"))
        keep("a", 11, "dark", dark = true)
        assertEquals("light", find("a"))
        assertEquals("dark", find("a", dark = true))
        assertTrue(screens.find("a", dark = true, changedAt = 0)!!.exact)
    }

    @Test
    fun aPictureAtAnotherTextSizeStaysAndIsNotExact() = runTest {
        keep("a", 10, "normal")
        assertTrue(screens.find("a", false, 0, textSize = 100)!!.exact)
        val large = screens.find("a", false, 0, textSize = 150)
        assertEquals("normal", large?.file?.readText())
        assertFalse(large!!.exact)
        // Opening the app again takes a new one, and the old one goes.
        keep("a", 20, "large", textSize = 150)
        assertEquals("large", find("a", textSize = 150))
        assertTrue(screens.find("a", false, 0, textSize = 150)!!.exact)
        assertEquals(1, files())
    }

    /** Which picture a tile shows, or none: then it says in words what is saved. */
    @Test
    fun theFaceIsAPictureOnlyWhileItIsTrue() {
        fun taken(dark: Boolean, at: Long, textSize: Int = 100) =
            LastScreen(File("$dark-$at-$textSize"), dark, at, textSize)
        val light = taken(false, 10)
        val dark = taken(true, 20)
        assertNull("no picture yet", choose(emptyList(), dark = false, textSize = 100, changedAt = 0))
        assertNull(
            "undone in Activity, or changed by the assistant",
            choose(listOf(light, dark), false, 100, changedAt = 21),
        )
        assertEquals(
            "only the newer one is still true",
            dark.file,
            choose(listOf(light, dark), true, 100, changedAt = 15)?.file,
        )
        assertNull("and it is in the other look", choose(listOf(light, dark), false, 100, changedAt = 15))
        assertNull(
            "one from the other look is never shown",
            choose(listOf(light), dark = true, textSize = 100, changedAt = 10),
        )
        // Only the text size has changed: the old picture stays.
        assertEquals(light.file, choose(listOf(light), dark = false, textSize = 130, changedAt = 10)?.file)
        assertFalse(choose(listOf(light), dark = false, textSize = 130, changedAt = 10)!!.exact)
        // One in this look is shown, however new the one in the other is.
        val mine = choose(listOf(light, dark), dark = false, textSize = 100, changedAt = 0)
        assertEquals(light.file, mine?.file)
        assertTrue(mine!!.exact)
    }

    @Test
    fun aPictureFromBeforeTheTextSizeWasKeptCountsAsNormal() = runTest {
        File(folder.root, "a").mkdirs()
        File(folder.root, "a/light-10").writeText("old")
        assertEquals("old", find("a"))
        assertTrue(screens.find("a", false, 0)!!.exact)
        File(folder.root, "a/light-x-y-z").writeText("not one of ours")
        assertEquals("old", find("a"))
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
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking { screens.keep("a", false, 20) { throw IOException("Full") } }
        }
        assertEquals("old", find("a"))
    }
}
