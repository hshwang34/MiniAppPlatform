package dev.miniapp.platform

import android.app.Dialog
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.core.Answer
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.connections.QuestionWords
import dev.miniapp.platform.connections.Tick
import dev.miniapp.platform.connections.TouchGuard
import dev.miniapp.platform.ui.KeyDefenses
import dev.miniapp.platform.ui.QuestionSheet
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A yes to a question lets data be read or leave the phone. These check that only a yes that was meant counts. */
@RunWith(AndroidJUnit4::class)
class QuestionSheetTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val answers = CopyOnWriteArrayList<Answer>()
    private val closes = AtomicInteger()

    private val service = QuestionWords(
        title = "Let Run planner use Weather?",
        lines = listOf("It asks Open-Meteo for the forecast.", "Open-Meteo also sees your internet address."),
        yes = "Allow", no = "Not now",
    )
    private val health = QuestionWords(
        title = "Let Sleep and weather read your health data?",
        ticks = listOf(Tick("sleep", "Sleep"), Tick("heart_rate", "Heart rate")),
        lines = listOf("This app has no way to send it anywhere."),
        reason = "To compare your nights.", yes = "Allow", no = "Not now",
    )
    private val sending = QuestionWords(
        title = "Let Club runs send your health data to this address?",
        addresses = listOf("https://api.example.org/v1/"),
        lines = listOf("We don't know who runs this address. What was sent can't be taken back."),
        yes = "Allow sending", no = "Keep them apart", noIsMain = true,
    )

    private fun show(
        words: QuestionWords, guard: TouchGuard? = null, keys: KeyDefenses = KeyDefenses.BOTH,
        test: (ActivityScenario<MainActivity>) -> Unit,
    ) = ActivityScenario.launch(MainActivity::class.java).use { scenario ->
        scenario.onActivity {
            it.setContent {
                PlatformTheme {
                    if (guard == null) QuestionSheet(words, { answers += it }, { closes.incrementAndGet() }, keys = keys)
                    else QuestionSheet(words, { answers += it }, { closes.incrementAndGet() }, guard, keys)
                }
            }
        }
        test(scenario)
    }

    private fun waitEnabled(text: String) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().size == 1 }

    /** Until a touch that starts now counts: the question has been in front for longer than it takes to settle. */
    private fun settle(text: String) {
        waitEnabled(text)
        // The test's clock for the screen can run ahead of the phone's, and touches carry the phone's time.
        Thread.sleep(2 * TouchGuard.SETTLE_MILLIS)
    }

    @Test
    fun allowAnswersYesAndTheWordsAreAllThere() = show(service) {
        compose.onNodeWithText("Let Run planner use Weather?").assertIsDisplayed()
        compose.onNodeWithText("Open-Meteo also sees your internet address.").assertIsDisplayed()
        settle("Allow")
        compose.onNodeWithText("Allow").performClick()
        compose.waitUntil(TIMEOUT) { answers.size == 1 }
        assertEquals(Answer(allowed = true), answers.single())
        assertEquals(0, closes.get())
    }

    @Test
    fun notNowAllowsNothing() = show(service) {
        settle("Not now")
        compose.onNodeWithText("Not now").performClick()
        compose.waitUntil(TIMEOUT) { closes.get() == 1 }
        assertTrue(answers.isEmpty())
    }

    @Test
    fun aTouchThatBeganBeforeTheQuestionStoodStillCountsForNothing() {
        // For this guard the question appears a minute from now, so every touch of the test began before it.
        val early = TouchGuard(now = { SystemClock.uptimeMillis() + 60_000 })
        show(service, early) {
            waitEnabled("Allow")
            compose.onNodeWithText("Allow").performClick()
            compose.onNodeWithText("Not now").performClick()
            instrumentation.waitForIdleSync()
            Thread.sleep(500)
            assertTrue(answers.isEmpty())
            assertEquals(0, closes.get())
        }
    }

    @Test
    fun noKeyAnswers() = show(service) {
        settle("Allow")
        // A key that was held when the question came, or that another app sent.
        for (key in listOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_TAB)) {
            instrumentation.sendKeyDownUpSync(key)
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        instrumentation.waitForIdleSync()
        Thread.sleep(300)
        assertTrue(answers.isEmpty())
        assertEquals(0, closes.get())
    }

    // The two defenses against keys, each without the other. The control shows that a key answers when both are gone,
    // so the tests after it would fail if their one defense were taken out of the sheet.

    private val pressing = listOf(
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_CENTER,
    )

    private fun focusedNodes() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().size

    /** Moves the keyboard's focus as far as it will go, then presses with every key that presses. */
    private fun tabAndPress(): Int {
        var focused = 0
        repeat(4) {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            instrumentation.waitForIdleSync()
            focused = maxOf(focused, focusedNodes())
            if (focused > 0 && answers.isEmpty() && closes.get() == 0) {
                // On whatever has the focus now.
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
                instrumentation.waitForIdleSync()
            }
        }
        for (key in pressing) instrumentation.sendKeyDownUpSync(key)
        instrumentation.waitForIdleSync()
        Thread.sleep(300)
        return focused
    }

    @Test
    fun controlWithNeitherDefenseAKeyAnswers() = show(service, keys = KeyDefenses.NEITHER) {
        settle("Allow")
        assertTrue("a button took the focus", tabAndPress() > 0)
        compose.waitUntil(TIMEOUT) { answers.size + closes.get() > 0 }
    }

    @Test
    fun withNothingToFocusNoKeyAnswersEvenUnfiltered() = show(service, keys = KeyDefenses.ONLY_NO_FOCUS) {
        settle("Allow")
        assertEquals("nothing in the question takes the focus", 0, tabAndPress())
        assertTrue(answers.isEmpty())
        assertEquals(0, closes.get())
    }

    @Test
    fun withTheKeysFilteredAFocusedButtonIsNotPressed() = show(service, keys = KeyDefenses.ONLY_FILTERED) {
        settle("Allow")
        // The focus does move here, as in the control. The keys still press nothing.
        assertTrue("a button took the focus", tabAndPress() > 0)
        assertTrue(answers.isEmpty())
        assertEquals(0, closes.get())
    }

    @Test
    fun aTickedBoxIsNotChangedByAKeyEither() = show(health, keys = KeyDefenses.ONLY_FILTERED) {
        settle("Allow")
        tabAndPress()
        assertTrue(answers.isEmpty())
        // Both are still ticked: allowing now allows both.
        compose.onNodeWithText("Allow").performClick()
        compose.waitUntil(TIMEOUT) { answers.size == 1 }
        assertEquals(Answer(allowed = true, operations = setOf("sleep", "heart_rate")), answers.single())
    }

    // Touches that began too early

    private fun center(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInWindow.center

    /** The sheet's own window, which lies above the activity's. */
    private fun sheetWindow() = WindowInspector.getGlobalWindowViews().last()

    /**
     * Sends one step of a touch to the sheet as Android would, with every finger that is on the glass.
     *
     * @param fingers where each finger is, by its number.
     * @param changed the finger that went down or up in this step.
     */
    private fun touch(downAt: Long, action: Int, fingers: Map<Int, Offset>, changed: Int) {
        val ids = fingers.keys.sorted()
        val properties = ids.map { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = ids.map { MotionEvent.PointerCoords().apply { x = fingers.getValue(it).x; y = fingers.getValue(it).y; pressure = 1f; size = 1f } }
        val masked = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            action or (ids.indexOf(changed) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        } else action
        instrumentation.runOnMainSync {
            val event = MotionEvent.obtain(
                downAt, SystemClock.uptimeMillis(), masked, ids.size, properties.toTypedArray(), coords.toTypedArray(), 0, 0, 1f, 1f,
                0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
            )
            sheetWindow().dispatchTouchEvent(event)
            event.recycle()
        }
        instrumentation.waitForIdleSync()
    }

    /** Until the sheet is fully up, which is the moment from which it counts the time to settle. */
    private fun waitForTheSheet(text: String) {
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size == 1 }
        instrumentation.runOnMainSync { check(WindowInspector.getGlobalWindowViews().size >= 2) { "The sheet has no window yet" } }
    }

    @Test
    fun aFingerThatWentDownBeforeTheQuestionSettledAllowsNothingWhenItLifts() = show(service) {
        waitForTheSheet("Allow")
        // Aimed at whatever was there before the question. It lands where "Allow" now is.
        val at = center("Allow")
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, mapOf(0 to at), 0)
        // The question settles under the finger, and its buttons can be pressed by now.
        settle("Allow")
        touch(down, MotionEvent.ACTION_MOVE, mapOf(0 to at), 0)
        touch(down, MotionEvent.ACTION_UP, mapOf(0 to at), 0)
        Thread.sleep(300)
        assertTrue("a touch from before the question answered it", answers.isEmpty())
        assertEquals(0, closes.get())
        // The same finger, put down again now, does answer. So it was the early start that was refused.
        val again = SystemClock.uptimeMillis()
        touch(again, MotionEvent.ACTION_DOWN, mapOf(0 to at), 0)
        touch(again, MotionEvent.ACTION_UP, mapOf(0 to at), 0)
        compose.waitUntil(TIMEOUT) { answers.size == 1 }
    }

    @Test
    fun aSecondFingerOfATouchThatBeganTooEarlyAllowsNothing() = show(service) {
        waitForTheSheet("Allow")
        val resting = center("Let Run planner use Weather?")
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, mapOf(0 to resting), 0)
        settle("Allow")
        // The first finger never left. A second one taps "Allow" and then "Not now", long after the question settled.
        for (button in listOf("Allow", "Not now")) {
            val both = mapOf(0 to resting, 1 to center(button))
            touch(down, MotionEvent.ACTION_POINTER_DOWN, both, 1)
            touch(down, MotionEvent.ACTION_POINTER_UP, both, 1)
        }
        // And the first finger slides onto the button and lifts there.
        touch(down, MotionEvent.ACTION_MOVE, mapOf(0 to center("Allow")), 0)
        touch(down, MotionEvent.ACTION_UP, mapOf(0 to center("Allow")), 0)
        Thread.sleep(300)
        assertTrue("part of a touch from before the question answered it", answers.isEmpty())
        assertEquals(0, closes.get())
    }

    @Test
    fun goingBackIsNotNow() = show(service) {
        settle("Allow")
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(TIMEOUT) { closes.get() == 1 }
        assertTrue(answers.isEmpty())
    }

    @Test
    fun tappingBesideTheQuestionIsNotNow() = show(service) {
        settle("Allow")
        val screen = instrumentation.targetContext.resources.displayMetrics
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, screen.widthPixels / 2f, screen.heightPixels / 12f, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        compose.waitUntil(TIMEOUT) { closes.get() == 1 }
        assertTrue(answers.isEmpty())
    }

    /** Taps the middle of a button with a touch as Android delivers it, with [flags] as Android would set them. */
    private fun tap(text: String, flags: Int) {
        val bounds = compose.onNodeWithText(text).fetchSemanticsNode().boundsInWindow
        instrumentation.runOnMainSync {
            // The sheet has a window of its own, above the activity's.
            val sheet = WindowInspector.getGlobalWindowViews().last { it.hasWindowFocus() }
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
                val coords = arrayOf(MotionEvent.PointerCoords().apply { x = bounds.center.x; y = bounds.center.y; pressure = 1f; size = 1f })
                val event = MotionEvent.obtain(
                    now, now + if (action == MotionEvent.ACTION_UP) 50 else 0, action, 1, properties, coords, 0, 0, 1f, 1f, 0, 0,
                    InputDevice.SOURCE_TOUCHSCREEN, flags,
                )
                sheet.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        instrumentation.waitForIdleSync()
    }

    @Test
    fun aTouchThroughAnotherAppsWindowIsDropped() = show(service) {
        settle("Allow")
        tap("Allow", MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        Thread.sleep(300)
        assertTrue("a touch through an overlay answered", answers.isEmpty())
        assertEquals(0, closes.get())
    }

    @Test
    fun controlTheSameTouchWithNothingOverItAnswers() = show(service) {
        settle("Allow")
        tap("Allow", flags = 0)
        compose.waitUntil(TIMEOUT) { answers.size == 1 }
    }

    @Test
    fun nothingCanBeAllowedWhileAnotherWindowIsInFront() = show(service) { scenario ->
        settle("Allow")
        lateinit var cover: Dialog
        scenario.onActivity { cover = Dialog(it).apply { setTitle("In front"); show() } }
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Allow") and isEnabled()).fetchSemanticsNodes().isEmpty() }
        repeat(10) {
            compose.mainClock.advanceTimeBy(100)
            Thread.sleep(50)
            compose.onNodeWithText("Allow").assertIsNotEnabled()
            compose.onNodeWithText("Not now").assertIsNotEnabled()
        }
        scenario.onActivity { cover.dismiss() }
        waitEnabled("Allow")
        assertTrue(answers.isEmpty())
    }

    @Test
    fun eachHealthTypeIsTickedOnItsOwnAndNothingCanBeAllowedWithNone() = show(health) {
        compose.onNodeWithText("To compare your nights.", substring = true).assertIsDisplayed()
        settle("Allow")
        compose.onNodeWithText("Heart rate").performClick()
        compose.onNodeWithText("Sleep").performClick()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Allow") and isEnabled()).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Allow").assertIsNotEnabled().performClick()
        assertTrue(answers.isEmpty())
        compose.onNodeWithText("Sleep").performClick()
        waitEnabled("Allow")
        compose.onNodeWithText("Allow").performClick()
        compose.waitUntil(TIMEOUT) { answers.size == 1 }
        assertEquals(Answer(allowed = true, operations = setOf("sleep")), answers.single())
    }

    @Test
    fun keepingApartIsWhatClosingMeansForSending() = show(sending) {
        compose.onNodeWithText("https://api.example.org/v1/").assertIsDisplayed()
        settle("Keep them apart")
        compose.onNodeWithText("Keep them apart").performClick()
        compose.waitUntil(TIMEOUT) { closes.get() == 1 }
        assertTrue(answers.isEmpty())
    }

    @Test
    fun allowSendingIsTheOnlyWayToAYes() = show(sending) {
        settle("Allow sending")
        compose.onNodeWithText("Allow sending").performClick()
        compose.waitUntil(TIMEOUT) { answers.size == 1 }
        assertEquals(Answer(allowed = true), answers.single())
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
