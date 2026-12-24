package dev.miniapp.platform.web

import dev.miniapp.core.testing.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Back goes through an app's own screens, and always out of the app in the end. */
class PageHistoryTest {
    private val clock = FakeClock()
    private val history = PageHistory(clock)

    /** As the browser does: it says where the page is after every step. */
    private var place = 0
    private fun page(steps: Int) {
        place += steps
        history.visited(place)
    }

    private fun back() {
        history.back()
        page(-1)
    }

    @Test
    fun theFirstScreenLeavesTheApp() {
        history.visited(0)
        assertFalse(history.canGoBack.value)
    }

    @Test
    fun eachInnerScreenIsOneStep() {
        page(1)
        clock.advance(5_000)
        page(1)
        assertTrue(history.canGoBack.value)
        back()
        assertTrue("the first inner screen is next", history.canGoBack.value)
        // However quickly they follow each other.
        back()
        assertFalse(history.canGoBack.value)
    }

    @Test
    fun anAppThatGoesBackItselfNeedsNoMoreBack() {
        page(1)
        page(-1)
        assertFalse(history.canGoBack.value)
    }

    @Test
    fun anInnerScreenAfterABackCountsAgain() {
        page(1)
        back()
        clock.advance(2_000)
        page(1)
        assertTrue(history.canGoBack.value)
    }

    @Test
    fun aPageThatComesBackAtOnceCantHoldThePerson() {
        page(1)
        back()
        clock.advance(100)
        page(1)
        assertFalse("the next Back leaves", history.canGoBack.value)
    }

    @Test
    fun aPageWithEndlessScreensCantHoldThePerson() {
        repeat(500) { page(1) }
        var backs = 0
        while (history.canGoBack.value) {
            back()
            backs++
        }
        assertEquals(PageHistory.MAX_STEPS, backs)
    }

    @Test
    fun aPageThatDoesntAnswerCantHoldThePerson() {
        page(1)
        history.back()
        assertFalse("nothing was heard from the page", history.canGoBack.value)
    }
}
