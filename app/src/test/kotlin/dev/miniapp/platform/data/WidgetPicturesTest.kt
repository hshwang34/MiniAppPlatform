package dev.miniapp.platform.data

import dev.miniapp.core.WidgetButton
import dev.miniapp.core.WidgetFacts
import dev.miniapp.core.WidgetPiece
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A widget's picture is right only for exactly what it was drawn for. An older one never counts as current. */
class WidgetPicturesTest {
    @get:Rule val folder = TemporaryFolder()
    private val pictures by lazy { WidgetPictures(folder.root) }
    private val key =
        WidgetKey("a", "r1", "s1", "2026-12-25", dark = false, textSize = 100, wide = false, width = 400, height = 360)

    private suspend fun keep(key: WidgetKey, picture: String, label: String = "") =
        pictures.keep(key, WidgetFacts(label)) { it.write(picture.encodeToByteArray()) }
    private suspend fun shown(key: WidgetKey) =
        pictures.find(key)?.let { it.open().use { input -> input.readBytes().decodeToString() } to it.current }
    private fun files() = folder.root.walk().filter(File::isFile).count()

    @Test
    fun aPictureIsCurrentForExactlyItsKey() = runTest {
        assertNull(pictures.find(key))
        keep(key, "drawn", "3 notes")
        val kept = pictures.find(key)!!
        assertTrue(kept.current)
        assertEquals("3 notes", kept.label)
        assertEquals(
            "only the picture, without the words",
            "drawn",
            kept.open().use { it.readBytes().decodeToString() },
        )
        assertEquals(1, pictures.version.value)
    }

    @Test
    fun theButtonsAndPiecesStayWithTheirPicture() = runTest {
        val facts =
            WidgetFacts(
                "5 of 8",
                listOf(WidgetButton("drink", "Add a glass", 0.5f, 0.5f, 0.25f, 0.25f, 1f)),
                listOf(WidgetPiece(0f, 0f, 0.5f, 1f, 0.5f)),
            )
        pictures.keep(key, facts) { it.write("drawn".encodeToByteArray()) }
        assertEquals(facts, pictures.find(key)!!.facts)
        assertEquals("drawn" to true, shown(key))
        assertEquals("also for the list of apps to choose from", facts, pictures.latest(key.appId, key.dark)!!.facts)
    }

    @Test
    fun aPictureFromBeforeThereWereButtonsIsDrawnAgain() = runTest {
        keep(key, "drawn")
        val old = "3 notes".encodeToByteArray()
        folder.root.walk().first(File::isFile).writeBytes(
            byteArrayOf(0, 0, 0, old.size.toByte()) + old + byteArrayOf(1),
        )
        assertNull(pictures.find(key))
    }

    @Test
    fun anythingElseMakesItOldAndItMayOnlyBeShownAsOld() = runTest {
        keep(key, "drawn")
        val others = mapOf(
            "the data" to key.copy(stamp = "s2"),
            "the day" to key.copy(date = "2026-12-26"),
            "the text size" to key.copy(textSize = 130),
            "the width" to key.copy(width = 800),
            "the height" to key.copy(height = 372),
            "the version" to key.copy(revision = "r2"),
        )
        for ((what, other) in others) assertEquals(what, "drawn" to false, shown(other))
        assertEquals("drawn" to true, shown(key))
    }

    /** A dark picture on a light board is a black block, and a small one in a wide tile is another drawing. */
    @Test
    fun aPictureInTheOtherLookOrForTheOtherSizeIsNotShownAtAll() = runTest {
        keep(key, "drawn")
        assertNull(pictures.find(key.copy(dark = true)))
        assertNull(pictures.find(key.copy(wide = true)))
        assertNull("another app's", pictures.find(key.copy(appId = "b")))
    }

    @Test
    fun aNewPictureTakesThePlaceOfTheOldOneAndLeavesTheOtherLookAlone() = runTest {
        keep(key, "first")
        keep(key.copy(dark = true), "dark")
        keep(key.copy(wide = true), "wide")
        keep(key.copy(stamp = "s2"), "second")
        assertEquals("second" to true, shown(key.copy(stamp = "s2")))
        assertEquals("the one before is not kept beside it", "second" to false, shown(key))
        assertEquals("dark" to true, shown(key.copy(dark = true)))
        assertEquals("wide" to true, shown(key.copy(wide = true)))
        assertEquals(3, files())
    }

    @Test
    fun aWidgetOnTheHomeScreenKeepsItsOwnPictureBesideTheTiles() = runTest {
        val home = key.copy(width = 446, height = 357, where = "home7-")
        keep(key, "tile")
        keep(home, "home")
        keep(home.copy(where = "home71-"), "another")
        assertEquals("tile" to true, shown(key))
        assertEquals("home" to true, shown(home))
        assertEquals(3, files())
        // Its next picture replaces only its own.
        keep(home.copy(stamp = "s2"), "newer")
        assertEquals("tile" to true, shown(key))
        assertEquals("newer" to false, shown(home))
        assertEquals(3, files())
    }

    @Test
    fun aWidgetThatWasTakenOffTheHomeScreenLeavesNoPictureBehind() = runTest {
        fun home(id: Int, app: String = "a") = key.copy(appId = app, where = WidgetKey.onHomeScreen(id))
        keep(key, "tile")
        for (gone in listOf(home(7), home(7).copy(dark = true), home(7, "b"))) keep(gone, "gone")
        keep(home(71), "stays")
        pictures.keepOnlyHomeWidgets(setOf(71))
        assertNull(pictures.find(home(7)))
        assertEquals("tile" to true, shown(key))
        assertEquals("stays" to true, shown(home(71)))
        assertEquals(2, files())
    }

    @Test
    fun theSameKeyDrawnAgainReplacesThePicture() = runTest {
        keep(key, "first")
        keep(key, "again")
        assertEquals("again" to true, shown(key))
        assertEquals(1, files())
    }

    @Test
    fun aRemovedAppsPicturesGoAndOneThatWasStillBeingDrawnIsNotKept() = runTest {
        keep(key, "drawn")
        keep(key.copy(appId = "b"), "other")
        assertEquals(setOf("a", "b"), pictures.appIds())
        pictures.forget("a")
        assertNull(pictures.find(key))
        keep(key, "late")
        keep(key.copy(stamp = "s2"), "later")
        assertNull(pictures.find(key))
        assertEquals(setOf("b"), pictures.appIds())
        assertEquals("other" to true, shown(key.copy(appId = "b")))
        assertEquals(1, files())
    }

    @Test
    fun onlyThePicturesOfAppsThatAreHereStay() = runTest {
        keep(key, "drawn")
        keep(key.copy(appId = "b"), "other")
        pictures.keepOnly(setOf("b"))
        assertNull(pictures.find(key))
        assertNotNull(pictures.find(key.copy(appId = "b")))
    }

    @Test
    fun aFileThatIsNoPictureIsDeletedAndCountsAsNone() = runTest {
        keep(key, "drawn")
        folder.root.walk().first(File::isFile).writeBytes(byteArrayOf(1, 2))
        assertNull(pictures.find(key))
        assertEquals(0, files())
        folder.root.resolve("a").resolve("small-light-zz").writeBytes(byteArrayOf(127, 127, 127, 127, 1))
        assertNull("words that are longer than any widget's", pictures.find(key))
    }

    @Test
    fun keysThatDifferInAnythingHaveDifferentFilesAndNoneSaysWhatIsSaved() {
        val all = listOf(
            key, key.copy(stamp = "s2"), key.copy(date = "2026-12-26"), key.copy(textSize = 130), key.copy(width = 800),
            key.copy(height = 372), key.copy(revision = "r2"), key.copy(dark = true), key.copy(wide = true),
        )
        assertEquals(all.size, all.map { it.fileName }.toSet().size)
        assertFalse(key.fileName.contains("s1") || key.fileName.contains("r1"))
        assertEquals(
            key.state,
            key.copy(date = "2026-12-26", dark = true, textSize = 130, wide = true, width = 1, height = 1).state,
        )
    }
}
