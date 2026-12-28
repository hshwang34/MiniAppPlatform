package dev.miniapp.platform.ui

import dev.miniapp.core.Actor
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.BoardApp
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangeLabel
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.TileSize
import dev.miniapp.screens.weekByWhom
import dev.miniapp.screens.weekInWords
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What Home and You say comes only from what is saved. */
class RealNumbersTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 12, 23)

    private fun saved(day: LocalDate, by: Actor = Actor.TOUCH, changes: Int = 1, undone: Boolean = false) = ReceiptSummary(
        "c", "a", "App", by, null, List(changes) { ChangeLabel(ChangeKind.CREATE, "Entry") },
        day.atTime(0, 5).atZone(zone).toInstant().toEpochMilli(), if (undone) 1 else null,
    )

    @Test
    fun aWeekCountsWhatWasSavedAndNotUndone() {
        val history = listOf(
            saved(today), saved(today, changes = 2), saved(today, undone = true), saved(today.minusDays(6)), saved(today.minusDays(7)),
            saved(today.minusDays(1), Actor.ASSISTANT),
        )
        assertEquals(Week(byYou = 4, byAssistant = 1, orMore = false), week(history, today, zone))
        assertEquals(Week(0, 0, false), week(emptyList(), today, zone))
        assertEquals(Week(0, 0, false), week(listOf(saved(today.minusDays(9))), today, zone))
    }

    @Test
    fun aFullHistorySaysThatItMayMissSome() {
        assertTrue(week(List(Gateway.MAX_HISTORY) { saved(today) }, today, zone).orMore)
        assertFalse("its oldest change is from before this week", week(List(Gateway.MAX_HISTORY) { saved(today.minusDays(it.toLong())) }, today, zone).orMore)
    }

    @Test
    fun theWeekIsOneSentence() {
        assertEquals("A quiet week", weekInWords(0, 0))
        assertEquals("Nothing was saved in your apps.", weekByWhom(0, 0))
        assertEquals("*1 change* this week", weekInWords(1, 0))
        assertNull("the person alone needs no second line", weekByWhom(1, 0))
        assertEquals("*24 changes* this week", weekInWords(21, 3))
        assertEquals("21 by you, 3 by the assistant.", weekByWhom(21, 3))
        assertEquals("All by the assistant.", weekByWhom(0, 2))
        assertEquals("*200+ changes* this week", weekInWords(150, 50, orMore = true))
    }

    @Test
    fun homeSaysOnlyWhatIsCounted() {
        fun board(vararg items: Int) = items.map { BoardApp(InstalledApp("a", "p", "App", "1", 1, "r", "s", "{}", 0), TileSize.SMALL, it) }
        assertEquals("", lead(board()))
        // Each tile already says that nothing is saved.
        assertEquals("", lead(board(0, 0)))
        // One tile says it all.
        assertEquals("", lead(board(1)))
        assertEquals("", lead(board(12)))
        assertEquals("*1 saved item* in one app", lead(board(1, 0)))
        assertEquals("*5 saved items* in one app", lead(board(5, 0)))
        assertEquals("*7 saved items* in 2 apps", lead(board(5, 2, 0)))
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
        for (other in listOf(null, "", "MAKE", "home", "AccessRoute")) assertNull(routeOf(other))
    }

    @Test
    fun aSaveAnUndoAndANewVersionEachMakeAPictureOld() {
        val app = InstalledApp("a", "test.a", "App", "1", 1, "r", "s", "{}", installedAt = 50)
        fun change(savedAt: Long, undoneAt: Long? = null) = ReceiptSummary("c", "a", "App", Actor.TOUCH, null, emptyList(), savedAt, undoneAt)
        assertEquals(50, lastChange(app, emptyList()))
        assertEquals(70, lastChange(app, listOf(change(70), change(60))))
        assertEquals("an older change that was undone later", 90, lastChange(app, listOf(change(70), change(60, undoneAt = 90))))
        assertEquals(50, lastChange(app, listOf(change(40))))
    }

    @Test
    fun onlyAChangeFromOutsideMakesAnOpenPageOld() {
        fun change(actor: Actor, savedAt: Long, undoneAt: Long? = null) = ReceiptSummary("c", "a", "App", actor, null, emptyList(), savedAt, undoneAt)
        assertFalse(changedOutside(emptyList(), openedAt = 50))
        assertFalse("the page saved it", changedOutside(listOf(change(Actor.TOUCH, 60)), openedAt = 50))
        assertFalse("the page came after it", changedOutside(listOf(change(Actor.ASSISTANT, 40, undoneAt = 45)), openedAt = 50))
        assertTrue("the assistant saved it", changedOutside(listOf(change(Actor.TOUCH, 70), change(Actor.ASSISTANT, 60)), openedAt = 50))
        assertTrue("in the same moment", changedOutside(listOf(change(Actor.ASSISTANT, 50)), openedAt = 50))
        assertTrue("undone in Activity or a notice", changedOutside(listOf(change(Actor.TOUCH, 40, undoneAt = 60)), openedAt = 50))
    }

    /** A tile never shows a picture that is no longer true, and never the app's name a second time. */
    @Test
    fun aTileShowsAPictureOrSaysWhatIsSaved() {
        assertEquals("nothing flashes before it is known", Face.NOTHING, face(known = false, picture = false, kept = false, keep = false))
        assertEquals(Face.PICTURE, face(known = true, picture = true, kept = false, keep = false))
        assertEquals("undone in Activity, changed by the assistant, or never opened", Face.WORDS, face(known = true, picture = false, kept = false, keep = false))
        assertEquals("the one from before is no longer true", Face.WORDS, face(known = true, picture = false, kept = true, keep = false))
        assertEquals("while arranging, a tile doesn't turn blank under the finger", Face.PICTURE, face(known = true, picture = false, kept = true, keep = true))
        assertEquals(Face.WORDS, face(known = true, picture = false, kept = false, keep = true))
    }
}
