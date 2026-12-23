package dev.miniapp.platform

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangePreview
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.PendingChange
import dev.miniapp.core.PreviewField
import dev.miniapp.core.PreviewValue
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.UsedTool
import dev.miniapp.core.ValueKind
import dev.miniapp.platform.ui.ConfirmSheet
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the app as a person would. The app is real, except that the test installs the packages. */
@RunWith(AndroidJUnit4::class)
class ScreenTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val fixtures = TestPlatform()
    private val context = fixtures.context
    private val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    private val gateway = app.gateway()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun removeEverything() = runBlocking<Unit> {
        app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") }
    }

    @After
    fun close() {
        scenario?.close()
        fixtures.close()
    }

    @Test
    fun aShortcutOpensQuickLog() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch(Shortcuts.intent(context, quickLog.appId))
        waitFor("Quick Log")
        withTimeout(20_000) { while ("Save" !in pageText()) delay(100) }
    }

    @Test
    fun aProposalIsPreviewedConfirmedAndUndone() = runBlocking<Unit> {
        proposeEntry(note = "Walk\u200B")
        compose.onNodeWithTag("changes").performScrollToNode(hasText("Walk⟦U+200B⟧"))
        // The app's own titles, not its keys.
        compose.onNodeWithTag("changes").performScrollToNode(hasText("Number"))
        assertEquals(0, gateway.activity().size)

        click("Confirm")
        waitFor("Saved. You can undo this in Activity.", scroll = true)
        assertEquals(1, gateway.activity().size)

        click("Activity")
        waitFor("Added Entry")
        click("Undo")
        withTimeout(TIMEOUT) { while (gateway.activity().single().undoneAt == null) delay(50) }
        assertNotNull(gateway.activity().single().undoneAt)
    }

    @Test
    fun aSavedItemIsFoundChangedAndDeleted() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(read = true, change = true))
        fixtures.save(gateway, quickLog, "entry", arguments("note" to "Walk\u200B", "value" to 30))
        launch()
        click("Command")
        waitFor("Basic tools")
        waitFor("Tools from Quick Log")

        find()
        // The characters that the app hid are visible here too.
        waitFor("Walk⟦U+200B⟧", scroll = true)
        clickBelow("Change")
        typeInto("Number", "45")
        clickRun()
        confirm()
        waitFor("Saved. You can undo this in Activity.", scroll = true)

        find()
        waitFor("45", scroll = true)
        clickBelow("Delete")
        clickRun()
        confirm()
        waitFor("Saved. You can undo this in Activity.", scroll = true)

        find()
        waitFor("Found nothing.", scroll = true)
        assertEquals(3, gateway.activity(quickLog.appId).size)
    }

    @Test
    fun runHidesTheKeyboardAndShowsTheButtons() = runBlocking<Unit> {
        proposeEntry(note = "Walk")
        compose.onNodeWithText("Confirm").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.waitUntil(TIMEOUT) { !keyboardVisible() }
    }

    @Test
    fun theCancelButtonSavesNothing() = cancels { click("Cancel") }

    @Test
    fun goingBackCancels() = cancels { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) }

    @Test
    fun swipingTheSheetAwayCancels() = cancels {
        compose.onNodeWithText("Change Quick Log?").performTouchInput {
            swipe(center, center + Offset(0f, 3_000f), durationMillis = 200)
        }
    }

    @Test
    fun tappingOutsideTheSheetCancels() = cancels {
        val screen = context.resources.displayMetrics
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                now, SystemClock.uptimeMillis(), action, screen.widthPixels / 2f, screen.heightPixels / 12f, 0,
            )
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    @Test
    fun aLongValueCannotPushTheButtonsAway() {
        showSheet(text = "long ".repeat(1_800), expiresIn = 60_000)
        compose.onNodeWithText("Confirm").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun confirmWaitsUntilEverythingHasBeenOnScreen() {
        val confirmed = AtomicInteger()
        showSheet(text = "long ".repeat(400), expiresIn = 60_000, confirmed)
        compose.onNodeWithText("1 change: 1 added").assertIsDisplayed()
        waitFor("Scroll to the end to confirm.")
        compose.onNodeWithText("Confirm").assertIsNotEnabled().performClick()
        assertEquals(0, confirmed.get())
        repeat(12) { compose.onNodeWithTag("changes").performTouchInput { swipeUp(durationMillis = 100) } }
        click("Confirm")
        assertEquals(1, confirmed.get())
    }

    @Test
    fun anExpiredChangeCanOnlyBeClosed() {
        val confirmed = AtomicInteger()
        val cancelled = AtomicInteger()
        showSheet(text = "Walk", expiresIn = 3_000, confirmed, cancelled)
        waitFor("This change expired. Nothing was saved.")
        assertEquals(0, compose.onAllNodesWithText("Confirm").size())
        assertEquals(0, compose.onAllNodesWithText("Cancel").size())
        click("Close")
        assertEquals(1, cancelled.get())
        assertEquals(0, confirmed.get())
    }

    @Test
    fun quickTapsOnAccessEndWhereTheLastOneLeftIt() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        launch()
        click("Access")
        waitFor("Read Quick Log")
        val read = compose.onNode(isToggleable() and hasText("Read Quick Log", substring = true))
        val change = compose.onNode(isToggleable() and hasText("Propose changes", substring = true))
        repeat(5) { read.performClick() }
        repeat(4) { change.performClick() }
        withTimeout(10_000) {
            while (gateway.assistantAccess(quickLog.appId) != AssistantAccess(read = true)) delay(50)
        }
        delay(500)
        assertEquals(AssistantAccess(read = true, change = false), gateway.assistantAccess(quickLog.appId))
    }

    @Test
    fun aHangingToolIsExplained() = runBlocking<Unit> {
        val probe = install("probe-app")
        gateway.setAssistantAccess(probe.appId, AssistantAccess(change = true))
        launch()
        click("Command")
        click("stage_then_hang")
        clickRun()
        waitFor("Probe took too long and was stopped. Nothing was saved.", scroll = true)
    }

    private fun cancels(close: () -> Unit) = runBlocking<Unit> {
        proposeEntry(note = "Walk")
        close()
        waitFor("Cancelled. Nothing was saved.", scroll = true)
        assertEquals(0, compose.onAllNodesWithText("Confirm").size())
        assertEquals(0, gateway.activity().size)
    }

    private suspend fun install(name: String): InstalledApp =
        gateway.install(fixtures.reader.read(fixtures.packageOf(name).inputStream()))

    private fun launch(intent: Intent = Intent(context, MainActivity::class.java)) {
        scenario = ActivityScenario.launch(intent)
    }

    /** Fills in and runs Quick Log's changing tool, up to the open confirmation. */
    private suspend fun proposeEntry(note: String) {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(change = true))
        launch()
        click("Command")
        click("Add entry")
        typeInto("Note", note)
        typeInto("Number", "30")
        clickRun()
        waitFor("Change Quick Log?")
        // The buttons work only once the sheet has come to rest.
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Confirm") and isEnabled()).size() == 1 }
    }

    /** Shows only the confirmation, which allows changes that would take long to make through an app. */
    private fun showSheet(
        text: String,
        expiresIn: Long,
        confirmed: AtomicInteger = AtomicInteger(),
        cancelled: AtomicInteger = AtomicInteger(),
    ) {
        val field = PreviewField("Note", before = null, after = PreviewValue(ValueKind.TEXT, text), changed = true)
        val change = PendingChange(
            changeId = "1", appId = "1", appName = "Test", tool = UsedTool("Add", ToolProvider.APP),
            changes = emptyList(),
            preview = listOf(ChangePreview(ChangeKind.CREATE, "Entry", listOf(field))),
            expiresAt = SystemClock.elapsedRealtime() + expiresIn, revision = "1",
        )
        launch()
        scenario!!.onActivity { activity ->
            activity.setContent {
                ConfirmSheet(change, { confirmed.incrementAndGet() }, { cancelled.incrementAndGet() })
            }
        }
        waitFor("Change Test?")
    }

    private fun click(text: String) {
        val button = hasText(text) and hasClickAction() and isEnabled()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() > 0 }
        compose.onNode(button).performClick()
    }

    private fun clickRun() = clickBelow("Run")

    /** Clicks something further down the Command screen. */
    private fun clickBelow(text: String) {
        compose.onNodeWithTag("command").performScrollToNode(hasText(text) and hasClickAction())
        compose.onNode(hasText(text) and hasClickAction()).performScrollTo()
        click(text)
    }

    private fun typeInto(label: String, text: String) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNodeWithTag("command").performScrollToNode(field)
        compose.onNode(field).performTextInput(text)
    }

    /** Confirm works only after the end of the preview has been on screen. */
    private fun confirm() {
        waitFor("Change Quick Log?")
        repeat(2) { compose.onNodeWithTag("changes").performTouchInput { swipeUp(durationMillis = 100) } }
        click("Confirm")
    }

    /** Runs the platform's find tool, whose choice is at the top of the screen. */
    private fun find() {
        compose.onNodeWithTag("command").performScrollToIndex(0)
        click("Find Entry")
        clickRun()
    }

    /** @param scroll also looks further down the Command screen, whose list only makes the rows in view. */
    private fun waitFor(text: String, scroll: Boolean = false) = compose.waitUntil(TIMEOUT) {
        if (scroll) try {
            compose.onNodeWithTag("command").performScrollToNode(hasText(text))
        } catch (_: AssertionError) {
            // Not there yet.
        }
        compose.onAllNodesWithText(text).size() > 0
    }

    private fun SemanticsNodeInteractionCollection.size() =
        fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private fun keyboardVisible(): Boolean {
        var visible = false
        scenario!!.onActivity {
            visible = ViewCompat.getRootWindowInsets(it.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return visible
    }

    private suspend fun pageText(): String {
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        return page?.run("document.body ? document.body.textContent : ''").orEmpty()
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
