package dev.miniapp.platform.ui.you

import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.BoardApp
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.TileSize
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.platform.ui.LibraryRoute
import dev.miniapp.platform.ui.PlaygroundRoute
import dev.miniapp.platform.ui.SettingsRoute
import dev.miniapp.platform.ui.YouRoute
import dev.miniapp.platform.ui.app.changedOutside
import dev.miniapp.platform.ui.home.Face
import dev.miniapp.platform.ui.home.face
import dev.miniapp.platform.ui.home.lastChange
import dev.miniapp.platform.ui.home.saved
import dev.miniapp.platform.ui.routeOf
import dev.miniapp.screens.MadeHere
import dev.miniapp.screens.Person
import dev.miniapp.screens.ProfileState
import dev.miniapp.screens.SETTINGS
import dev.miniapp.screens.followedInWords
import dev.miniapp.screens.madeInWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Home and You say comes only from what is saved. */
class RealNumbersTest {
    /** A profile never claims an app from the Playground, and never counts anyone but the person. */
    @Test
    fun yourAppsAreTheOnesYouMade() {
        fun app(id: String) = BoardApp(
            InstalledApp(id, "test.$id", id, "1", 1, "r", "s", "{}", installedAt = 1),
            TileSize.WIDE,
            savedItems = 0,
        )
        val board = listOf(app("mine"), app("ready"), app("remix"))
        assertEquals(listOf("mine", "remix"), board.madeHere(setOf("test.ready", "test.other")).map { it.app.appId })
        assertEquals("No apps made yet", madeInWords(0))
        assertEquals("1 app, only on this phone", madeInWords(1))
        assertEquals("3 apps, only on this phone", madeInWords(3))
    }

    @Test
    fun theExamplesAddUpAndAreNeverShared() {
        val none = ProfileState("Robin", emptyList())
        assertEquals("nothing to star without an app", none, none.withExamples())
        val own = ProfileState("Robin", listOf(MadeHere("a", "Jacket"), MadeHere("b", "Mood Year")))
        val shown = own.withExamples()
        assertEquals(shown.social!!.stars, shown.apps.sumOf { it.stars!! })
        assertEquals(shown.social!!.downloads, shown.apps.sumOf { it.downloads!! })
        assertEquals("the same each time", shown, own.withExamples())
        val work = shown.social!!.days.flatMap { it.work }.map { it.words }
        assertEquals(
            "each app is made once",
            listOf("Made Jacket", "Made Mood Year"),
            work.filter { it.startsWith("Made") },
        )
        assertTrue("and only changed after that", work.indexOf("Changed Mood Year") > work.indexOf("Made Mood Year"))
        assertEquals("Robin makes small apps with MiniApps: Jacket, Mood Year", pageInWords(own))
        assertEquals("I make small apps with MiniApps: Jacket", pageInWords(ProfileState("", own.apps.take(1))))
    }

    @Test
    fun followersAreToldByName() {
        val known = listOf(Person("Mia", 1), Person("Leo", 2), Person("Kai", 3))
        assertEquals("No followers yet", followedInWords(emptyList(), 0))
        assertEquals("Followed by Mia", followedInWords(known.take(1), 1))
        assertEquals("Followed by Mia and Leo", followedInWords(known.take(2), 2))
        assertEquals("Followed by Mia, Leo and 212 more", followedInWords(known, 214))
    }

    @Test
    fun accessIsToldInWords() {
        assertEquals("Off", AssistantAccess().inWords())
        assertEquals("Reads only", AssistantAccess(read = true).inWords())
        assertEquals("Changes only", AssistantAccess(change = true).inWords())
        assertEquals("Reads and changes", AssistantAccess(read = true, change = true).inWords())
    }

    @Test
    fun onlyThePlacesCanBeAskedFor() {
        assertEquals(LibraryRoute, routeOf("HOME"))
        assertEquals(PlaygroundRoute, routeOf("DISCOVER"))
        assertEquals(YouRoute, routeOf("YOU"))
        assertEquals(SettingsRoute, routeOf(SETTINGS))
        for (other in listOf(null, "", "MAKE", "home", "AccessRoute")) assertNull(routeOf(other))
    }

    @Test
    fun aSaveAnUndoAndANewVersionEachMakeAPictureOld() {
        val app = InstalledApp("a", "test.a", "App", "1", 1, "r", "s", "{}", installedAt = 50)
        fun change(savedAt: Long, undoneAt: Long? = null) =
            ReceiptSummary("c", "a", "App", Actor.TOUCH, null, emptyList(), savedAt, undoneAt)
        assertEquals(50, lastChange(app, emptyList()))
        assertEquals(70, lastChange(app, listOf(change(70), change(60))))
        assertEquals(
            "an older change that was undone later",
            90,
            lastChange(app, listOf(change(70), change(60, undoneAt = 90))),
        )
        assertEquals(50, lastChange(app, listOf(change(40))))
    }

    @Test
    fun onlyAChangeFromOutsideMakesAnOpenPageOld() {
        fun change(actor: Actor, savedAt: Long, undoneAt: Long? = null) =
            ReceiptSummary("c", "a", "App", actor, null, emptyList(), savedAt, undoneAt)
        assertFalse(changedOutside(emptyList(), openedAt = 50))
        assertFalse("the page saved it", changedOutside(listOf(change(Actor.TOUCH, 60)), openedAt = 50))
        assertFalse(
            "the page came after it",
            changedOutside(listOf(change(Actor.ASSISTANT, 40, undoneAt = 45)), openedAt = 50),
        )
        assertTrue(
            "the assistant saved it",
            changedOutside(listOf(change(Actor.TOUCH, 70), change(Actor.ASSISTANT, 60)), openedAt = 50),
        )
        assertTrue("in the same moment", changedOutside(listOf(change(Actor.ASSISTANT, 50)), openedAt = 50))
        assertTrue(
            "undone in Activity or a notice",
            changedOutside(listOf(change(Actor.TOUCH, 40, undoneAt = 60)), openedAt = 50),
        )
    }

    /** A tile never shows a picture that is no longer true, and never the app's name a second time. */
    @Test
    fun aTileShowsAPictureOrSaysWhatIsSaved() {
        assertEquals(
            "nothing flashes before it is known",
            Face.NOTHING,
            face(known = false, picture = false, kept = false, keep = false),
        )
        assertEquals(Face.PICTURE, face(known = true, picture = true, kept = false, keep = false))
        assertEquals(
            "undone in Activity, changed by the assistant, or never opened",
            Face.WORDS,
            face(known = true, picture = false, kept = false, keep = false),
        )
        assertEquals(
            "the one from before is no longer true",
            Face.WORDS,
            face(known = true, picture = false, kept = true, keep = false),
        )
        assertEquals(
            "while arranging, a tile doesn't turn blank under the finger",
            Face.PICTURE,
            face(known = true, picture = false, kept = true, keep = true),
        )
        assertEquals(Face.WORDS, face(known = true, picture = false, kept = false, keep = true))
    }
}
