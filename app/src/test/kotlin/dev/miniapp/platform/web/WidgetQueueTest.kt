package dev.miniapp.platform.web

import dev.miniapp.platform.data.WidgetKey
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which widget is drawn next, and what happens to one that fails. No widget may hold up another for long. */
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetQueueTest {
    private val free = MutableStateFlow(true)
    /** Every try, in order. */
    private val tried = mutableListOf<WidgetKey>()
    private val kept = mutableListOf<WidgetKey>()
    private var rests = 0
    /** What a try at an app's widget does. Without an entry it is drawn at once. */
    private val acts = HashMap<String, suspend (WidgetKey) -> Drawing>()

    private fun key(app: String, stamp: String = "s1", wide: Boolean = false, revision: String = "r1", dark: Boolean = false) =
        WidgetKey(app, revision, stamp, "2026-12-25", dark, 100, wide, 400, 360)

    private fun TestScope.queue(keep: suspend (WidgetKey, Drawing.Drawn) -> Unit = { key, _ -> kept += key }) = WidgetQueue(
        // Not the background scope: advanceUntilIdle does not wait for what runs there.
        this, free,
        draw = { key ->
            tried += key
            acts[key.appId]?.invoke(key) ?: Drawing.Drawn("") {}
        },
        keep = keep,
        rest = { rests++ },
    )

    @Test
    fun widgetsAreDrawnOneAfterTheOtherInTheOrderTheyWereAskedFor() = runTest {
        val queue = queue()
        var drawing = 0
        acts["a"] = { drawing++; delay(100); check(drawing == 1); drawing--; Drawing.Drawn("") {} }
        acts["b"] = acts.getValue("a")
        queue.request(key("a"))
        queue.request(key("b"))
        queue.request(key("c"))
        advanceUntilIdle()
        assertEquals(listOf(key("a"), key("b"), key("c")), kept)
    }

    @Test
    fun theNewestStateOfATileWinsAndKeepsItsPlace() = runTest {
        val queue = queue()
        queue.request(key("a", "s1"))
        queue.request(key("b"))
        queue.request(key("a", "s2"))
        queue.request(key("a", "s3"))
        advanceUntilIdle()
        assertEquals(listOf(key("a", "s3"), key("b")), tried)
    }

    @Test
    fun aSmallAndAWideTileOfOneAppWaitSideBySide() = runTest {
        val queue = queue()
        queue.request(key("a"))
        queue.request(key("a", wide = true))
        advanceUntilIdle()
        assertEquals(listOf(key("a"), key("a", wide = true)), kept)
    }

    @Test
    fun askingAgainForWhatWaitsOrIsBeingDrawnAddsNothing() = runTest {
        val queue = queue()
        acts["a"] = { delay(100); Drawing.Drawn("") {} }
        queue.request(key("a"))
        queue.request(key("b"))
        queue.request(key("b"))
        runCurrent()
        queue.request(key("a"))
        advanceUntilIdle()
        assertEquals(listOf(key("a"), key("b")), tried)
    }

    @Test
    fun whatThePersonJustChangedIsDrawnFirst() = runTest {
        val queue = queue()
        queue.request(key("a"))
        queue.request(key("b"))
        queue.request(key("c"))
        queue.request(key("c", "s2"), first = true)
        queue.request(key("d"), first = true)
        advanceUntilIdle()
        assertEquals(listOf(key("d"), key("c", "s2"), key("a"), key("b")), tried)
    }

    @Test
    fun nothingIsDrawnWhileAnotherPageExists() = runTest {
        val queue = queue()
        free.value = false
        queue.request(key("a"))
        advanceTimeBy(60_000)
        assertTrue(tried.isEmpty())
        assertEquals("what drawing needs is given up while it waits", 1, rests)
        free.value = true
        advanceUntilIdle()
        assertEquals(listOf(key("a")), kept)
    }

    @Test
    fun aWidgetThatGaveWayToAnAppIsDrawnAgainFirstAndThatIsNoFailure() = runTest {
        val queue = queue()
        var ways = 0
        acts["a"] = {
            // An app opened while this one was drawn.
            if (ways++ < 3) { free.value = false; Drawing.GaveWay } else Drawing.Drawn("") {}
        }
        queue.request(key("a"))
        queue.request(key("b"))
        repeat(3) {
            advanceUntilIdle()
            assertTrue("nothing else is drawn in the meantime", kept.isEmpty())
            assertFalse(queue.isStopped(key("a")))
            free.value = true
        }
        advanceUntilIdle()
        assertEquals(listOf(key("a"), key("b")), kept)
        assertEquals(4, tried.count { it == key("a") })
    }

    @Test
    fun aWidgetThatGaveWayIsNotDrawnAgainIfANewerStateCameInTheMeantime() = runTest {
        lateinit var queue: WidgetQueue
        acts["a"] = { key ->
            if (key.stamp == "s1") { free.value = false; queue.request(key("a", "s2")); Drawing.GaveWay } else Drawing.Drawn("") {}
        }
        queue = queue()
        queue.request(key("a"))
        advanceUntilIdle()
        free.value = true
        advanceUntilIdle()
        assertEquals(listOf(key("a", "s1"), key("a", "s2")), tried)
        assertEquals(listOf(key("a", "s2")), kept)
    }

    @Test
    fun aStuckWidgetIsEndedAfterFourSecondsTriedOnceMoreAfterTheOthersAndThenStopped() = runTest {
        val queue = queue()
        acts["a"] = { awaitCancellation() }
        queue.request(key("a"))
        queue.request(key("b"))
        queue.request(key("c"))

        advanceTimeBy(3_999)
        assertTrue(kept.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals("the next ones are not held up any longer", listOf(key("b"), key("c")), kept)
        assertFalse("one failure does not stop it", queue.isStopped(key("a")))

        advanceUntilIdle()
        assertEquals(listOf(key("a"), key("b"), key("c"), key("a")), tried)
        assertTrue(queue.isStopped(key("a")))
        assertEquals(8_000, currentTime)

        // Asking again changes nothing, whatever the day, the look or the size.
        queue.request(key("a"))
        queue.request(key("a", dark = true))
        advanceUntilIdle()
        assertEquals(4, tried.size)
        assertFalse("the app's other tile is judged by itself", queue.isStopped(key("a", wide = true)))
    }

    @Test
    fun aStoppedWidgetIsTriedAgainWhenItsAppsDataOrVersionChanges() = runTest {
        val queue = queue()
        acts["a"] = { Drawing.Failed }
        queue.request(key("a"))
        advanceUntilIdle()
        assertTrue(queue.isStopped(key("a")))

        acts.remove("a")
        queue.request(key("a", "s2"))
        advanceUntilIdle()
        assertEquals(listOf(key("a", "s2")), kept)
        assertFalse(queue.isStopped(key("a", "s2")))
        assertFalse("what it was stopped for is forgotten", queue.isStopped(key("a")))

        acts["a"] = { Drawing.Failed }
        queue.request(key("a", "s2", revision = "r2"))
        advanceUntilIdle()
        assertTrue(queue.isStopped(key("a", "s2", revision = "r2")))
    }

    @Test
    fun oneFailureIsForgottenOnceTheWidgetDrawsOrItsDataChanges() = runTest {
        val queue = queue()
        var fails = 1
        acts["a"] = { if (fails-- > 0) Drawing.Failed else Drawing.Drawn("") {} }
        queue.request(key("a"))
        advanceUntilIdle()
        assertEquals("the second try is quiet and counts", listOf(key("a")), kept)

        // New data fails once, which is its first failure and not its second.
        fails = 1
        queue.request(key("a", "s2"))
        advanceUntilIdle()
        assertFalse(queue.isStopped(key("a", "s2")))
        assertEquals(listOf(key("a"), key("a", "s2")), kept)
    }

    @Test
    fun aWidgetThatThrowsFailsLikeAnyOther() = runTest {
        val queue = queue()
        acts["a"] = { throw IllegalStateException("broken") }
        queue.request(key("a"))
        queue.request(key("b"))
        advanceUntilIdle()
        assertTrue(queue.isStopped(key("a")))
        assertEquals(listOf(key("b")), kept)
    }

    @Test
    fun aPhoneThatCanNotDrawWidgetsIsNotAskedAgainAndAgain() = runTest {
        val queue = queue()
        acts["a"] = { Drawing.Refused }
        queue.request(key("a"))
        advanceUntilIdle()
        assertTrue(queue.isStopped(key("a")))
        queue.request(key("a"))
        advanceUntilIdle()
        assertEquals(1, tried.size)
    }

    @Test
    fun anAppThatWentIsDroppedWithoutASecondTry() = runTest {
        val queue = queue()
        acts["a"] = { Drawing.Gone }
        queue.request(key("a"))
        queue.request(key("b"))
        queue.request(key("c"))
        // Removed before its turn came.
        queue.keepOnly(setOf("a", "b"))
        advanceUntilIdle()
        assertEquals(listOf(key("a"), key("b")), tried)
        assertFalse(queue.isStopped(key("a")))
    }

    @Test
    fun aPictureThatCanNotBeKeptDoesNotEndTheQueue() = runTest {
        val queue = queue { key, _ -> if (key.appId == "a") throw IOException("full") else kept += key }
        queue.request(key("a"))
        queue.request(key("b"))
        advanceUntilIdle()
        assertEquals(listOf(key("b")), kept)
        assertFalse(queue.isStopped(key("a")))
    }

    @Test
    fun nothingRunsAtRest() = runTest {
        val queue = queue()
        queue.request(key("a"))
        advanceUntilIdle()
        assertEquals(1, rests)
        advanceTimeBy(3_600_000)
        assertEquals(1, tried.size)
        // And it starts again by itself.
        queue.request(key("b"))
        advanceUntilIdle()
        assertEquals(listOf(key("a"), key("b")), kept)
        assertEquals(2, rests)
    }
}
