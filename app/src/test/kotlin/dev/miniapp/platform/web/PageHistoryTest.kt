package dev.miniapp.platform.web

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Back goes through an app's own screens, and always out of the app in the end. */
class PageHistoryTest {
    private val history = PageHistory()

    /** As the browser does: it says where the page is after every step. */
    private var place = 0
    private fun page(steps: Int) {
        place += steps
        history.visited(place)
    }

    private fun tap() {
        history.touch(MotionEvent.ACTION_DOWN)
        history.touch(MotionEvent.ACTION_UP)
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
        // At once, as a quick person does.
        tap()
        page(1)
        assertTrue(history.canGoBack.value)
    }

    /** At once or after five seconds: there is no clock here that a page could wait for. */
    @Test
    fun aPageThatComesBackByItselfCantHoldThePerson() {
        page(1)
        back()
        page(1)
        assertFalse("the next Back leaves", history.canGoBack.value)
        page(3)
        assertFalse(history.canGoBack.value)
    }

    @Test
    fun whatALongPressOpensCountsWhenTheFingerIsLifted() {
        page(1)
        back()
        history.touch(MotionEvent.ACTION_DOWN)
        page(1)
        assertFalse("it may still be Android's own gesture", history.canGoBack.value)
        history.touch(MotionEvent.ACTION_UP)
        assertTrue(history.canGoBack.value)
    }

    @Test
    fun aBackGestureIsNoTouch() {
        page(1)
        history.touch(MotionEvent.ACTION_DOWN)
        history.touch(MotionEvent.ACTION_CANCEL)
        back()
        page(1)
        history.touch(MotionEvent.ACTION_DOWN)
        history.touch(MotionEvent.ACTION_MOVE)
        history.touch(MotionEvent.ACTION_CANCEL)
        page(1)
        assertFalse(history.canGoBack.value)
    }

    @Test
    fun aKeyboardCountsButNotTheKeysThatLeave() {
        page(1)
        back()
        history.key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, isSystem = true)
        history.key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, isSystem = false)
        history.key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, isSystem = true)
        history.key(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, isSystem = false)
        page(1)
        assertFalse(history.canGoBack.value)
        history.key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, isSystem = false)
        page(1)
        assertTrue(history.canGoBack.value)
    }

    @Test
    fun aTapWithAScreenReaderCountsButNotItsFocus() {
        page(1)
        back()
        history.assisted(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        history.assisted(AccessibilityNodeInfo.ACTION_FOCUS)
        page(1)
        assertFalse("it moves its focus by itself", history.canGoBack.value)
        history.assisted(AccessibilityNodeInfo.ACTION_CLICK)
        page(1)
        assertTrue(history.canGoBack.value)
    }

    @Test
    fun oneTapDoesntGiveAPageMoreThanAFewSteps() {
        page(1)
        back()
        tap()
        repeat(500) { page(1) }
        var backs = 0
        while (history.canGoBack.value) {
            back()
            // It tries again after every one.
            page(2)
            backs++
        }
        assertEquals(PageHistory.MAX_STEPS, backs)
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

    @Test
    fun backPressesTheButtonOfAPageThatTellsNothing() {
        tap()
        history.buttonSeen(true)
        assertTrue(history.canGoBack.value)
        assertTrue("its own button is pressed", history.back())
        assertFalse("nothing more is known yet", history.canGoBack.value)
        history.buttonSeen(false)
        assertFalse("the first screen leaves the app", history.canGoBack.value)
    }

    @Test
    fun aPageThatAlwaysShowsAButtonCantHoldThePerson() {
        tap()
        history.buttonSeen(true)
        var backs = 0
        while (history.canGoBack.value) {
            assertTrue(history.back())
            history.buttonSeen(true)
            backs++
        }
        assertEquals(PageHistory.MAX_STEPS, backs)
        tap()
        history.buttonSeen(true)
        assertTrue("using the page starts the count again", history.canGoBack.value)
    }

    @Test
    fun aPageThatTellsOfItsScreensIsTakenAtItsWord() {
        page(1)
        history.buttonSeen(true)
        assertFalse("Back goes the web's way", history.back())
        page(-1)
        history.buttonSeen(true)
        assertFalse(history.canGoBack.value)
    }
}
