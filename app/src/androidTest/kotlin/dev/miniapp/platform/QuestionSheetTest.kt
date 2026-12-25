package dev.miniapp.platform

import android.app.Dialog
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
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

    private fun show(words: QuestionWords, guard: TouchGuard? = null, test: (ActivityScenario<MainActivity>) -> Unit) =
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    PlatformTheme {
                        if (guard == null) QuestionSheet(words, { answers += it }, { closes.incrementAndGet() })
                        else QuestionSheet(words, { answers += it }, { closes.incrementAndGet() }, guard)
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
