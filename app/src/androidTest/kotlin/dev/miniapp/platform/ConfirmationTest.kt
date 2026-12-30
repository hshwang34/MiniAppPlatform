package dev.miniapp.platform

import android.app.Dialog
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangePreview
import dev.miniapp.core.PendingChange
import dev.miniapp.core.PreviewField
import dev.miniapp.core.PreviewValue
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ToolOutcome
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.UsedTool
import dev.miniapp.core.ValueKind
import dev.miniapp.design.DarkColors
import dev.miniapp.design.LightColors
import dev.miniapp.design.PlatformTheme
import dev.miniapp.platform.ui.question.ChangeWords
import dev.miniapp.platform.ui.question.ConfirmSheet
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The question before a change is saved. Nothing but a clear yes may save. */
@RunWith(AndroidJUnit4::class)
class ConfirmationTest : AppOnScreen() {
    @Test
    fun goingBackCancels() = cancels { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK) }

    @Test
    fun swipingTheSheetAwayCancels() = cancels {
        compose.onNodeWithText("Add this to Quick Log?").performTouchInput {
            swipe(center, center + Offset(0f, 3_000f), durationMillis = 200)
        }
    }

    @Test
    fun tappingOutsideTheSheetCancels() = cancels {
        val screen = context.resources.displayMetrics
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                now,
                SystemClock.uptimeMillis(),
                action,
                screen.widthPixels / 2f,
                screen.heightPixels / 12f,
                0,
            )
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    @Test
    fun aLongValueCannotPushTheButtonsAway() {
        showSheet(text = "long ".repeat(1_800), expiresIn = 60_000)
        compose.onNodeWithText("Add to Test").assertIsDisplayed()
        compose.onNodeWithText("Don't add").assertIsDisplayed()
    }

    @Test
    fun approvingWaitsUntilEverythingHasBeenOnScreen() {
        val confirmed = AtomicInteger()
        showSheet(text = "long ".repeat(400), expiresIn = 60_000, confirmed)
        compose.onNodeWithText("1 change: 1 added").assertIsDisplayed()
        waitForPart("Scroll to the end, then tap Add.")
        compose.onNodeWithText("Add to Test").assertIsNotEnabled().performClick()
        assertEquals(0, confirmed.get())
        readToTheEnd()
        click("Add to Test")
        assertEquals(1, confirmed.get())
    }

    @Test
    fun anExpiredChangeCanOnlyBeClosed() {
        val confirmed = AtomicInteger()
        val cancelled = AtomicInteger()
        showSheet(text = "Walk", expiresIn = 3_000, confirmed, cancelled)
        waitFor("This change expired. Nothing was saved.")
        assertEquals(0, compose.onAllNodesWithText("Add to Test").size())
        assertEquals(0, compose.onAllNodesWithText("Don't add").size())
        click("Close")
        assertEquals(1, cancelled.get())
        assertEquals(0, confirmed.get())
    }

    @Test
    fun largeTextKeepsEveryActionInReach() {
        val before = shell("settings get system font_scale").toFloatOrNull() ?: 1f
        withSetting("settings put system font_scale 2.0", "settings put system font_scale $before") {
            val confirmed = AtomicInteger()
            val name = "Life in Pixels and Sounds"
            showSheet(text = "long ".repeat(40), expiresIn = 60_000, confirmed, appName = name, fields = 4)
            assertEquals(2f, context.resources.configuration.fontScale)
            compose.onNodeWithText("1 change: 1 added").assertIsDisplayed()
            compose.onNodeWithText("Add to $name").assertIsNotEnabled()
            val screen = context.resources.displayMetrics.heightPixels
            for (button in listOf("Add to $name", "Don't add")) {
                val node = compose.onNodeWithText(button)
                node.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertHasClickAction()
                assertTrue(button, node.fetchSemanticsNode().boundsInWindow.bottom <= screen)
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNode(hasText(button) and !hasClickAction(), useUnmergedTree = true)
                    .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
                val layout = layouts.single()
                val width = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
                // The size is in whole pixels, so up to one pixel of difference is only rounding.
                val fits = layout.multiParagraph.height <= layout.size.height + 1 && width <= layout.size.width + 1
                assertTrue(
                    "$button is cut off: $width in ${layout.size}",
                    fits && !layout.multiParagraph.didExceedMaxLines,
                )
            }
            // The question and the source stay readable, even when they have to scroll.
            compose.onNodeWithTag("changes").performScrollToNode(hasText("Note 3"))
            readToTheEnd()
            click("Add to $name")
            assertEquals(1, confirmed.get())
        }
    }

    @Test
    fun darkAndLightUseTheDesignTokens() {
        val before = shell("cmd uimode night").substringAfterLast(' ')
        for ((mode, colors) in listOf("yes" to DarkColors, "no" to LightColors)) {
            withSetting("cmd uimode night $mode", "cmd uimode night $before") {
                showSheet(text = "Walk", expiresIn = 60_000)
                compose.waitUntil(TIMEOUT) {
                    compose.onAllNodes(hasText("Add to Test") and isEnabled()).size() == 1
                }
                val approve = colorsOf(compose.onNodeWithText("Add to Test"))
                assertTrue("night $mode: approve", colors.draftFill in approve)
                val decline = colorsOf(compose.onNodeWithText("Don't add"))
                assertTrue("night $mode: sheet", colors.sheet in decline)
                assertTrue("night $mode: text", colors.ink in decline)
                assertFalse("night $mode: only the approve button is blue", colors.draftFill in decline)
                scenario!!.close()
                scenario = null
            }
        }
    }

    @Test
    fun theWordsMatchTheChange() {
        fun words(vararg kinds: ChangeKind) =
            ChangeWords(pending(kinds.map { ChangePreview(it, "Entry", emptyList()) }))
        val deletes = words(ChangeKind.DELETE, ChangeKind.DELETE)
        assertEquals("Delete 2 items from Test?", deletes.question)
        assertEquals("Delete 2 items from Test", deletes.approve)
        assertEquals("Don't delete", deletes.decline)
        assertEquals("Not deleted. Nothing was saved.", deletes.declined)
        val mixed = words(ChangeKind.CREATE, ChangeKind.DELETE)
        assertEquals("Save 2 changes to Test?", mixed.question)
        assertEquals("Save 2 changes to Test", mixed.approve)
        assertEquals("Don't save", mixed.decline)
        assertEquals("Saved to Test. You can undo this in Activity.", mixed.done)
        assertEquals("Change in Test", words(ChangeKind.UPDATE).approve)
    }

    @Test
    fun nothingCanBeApprovedWhileAnotherWindowIsInFront() {
        val confirmed = AtomicInteger()
        showSheet("x", expiresIn = 60_000, confirmed = confirmed)
        lateinit var cover: Dialog
        scenario!!.onActivity {
            cover = Dialog(it).apply {
                setTitle("In front")
                show()
            }
        }
        val approve = compose.onNode(hasText("Add to Test"))
        repeat(20) {
            compose.mainClock.advanceTimeBy(100)
            Thread.sleep(50)
            approve.assertIsNotEnabled()
        }
        scenario!!.onActivity { cover.dismiss() }
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Add to Test") and isEnabled()).size() == 1 }
        assertEquals(0, confirmed.get())
    }

    @Test
    fun aValueThatIsTakenCanOnlyBeClosed() {
        val confirmed = AtomicInteger()
        val cancelled = AtomicInteger()
        val conflict = "Another Entry already has the same Day."
        showSheet("Walk", 60_000, confirmed, cancelled, conflict = conflict)
        waitFor("$conflict This can't be saved.")
        assertEquals(0, compose.onAllNodesWithText("Add to Test").size())
        click("Close")
        compose.waitUntil(TIMEOUT) { cancelled.get() == 1 }
        assertEquals(0, confirmed.get())
    }

    /** Opens the confirmation for a real change of Quick Log, closes it with [close] and checks that it is gone. */
    private fun cancels(close: () -> Unit) = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(change = true))
        val change = (
            gateway.callTool(quickLog.appId, "add_entry", arguments("note" to "Walk", "value" to 30))
                as ToolOutcome.NeedsConfirmation
            ).change
        val cancelled = AtomicInteger()
        show(
            change,
            onConfirm = { runBlocking { gateway.confirm(change.changeId) } },
            onCancel = {
                runBlocking { gateway.cancel(change.changeId) }
                cancelled.incrementAndGet()
            },
        )
        // The buttons work only once the sheet has come to rest.
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText("Add to Quick Log") and isEnabled()).size() == 1 }
        close()
        compose.waitUntil(TIMEOUT) { cancelled.get() == 1 }
        // Nothing was saved, and nothing can save it later.
        val refusal = runCatching { gateway.confirm(change.changeId) }.exceptionOrNull() as Refusal
        assertEquals(RefusalCode.CHANGE_NOT_WAITING, refusal.code)
        assertEquals(0, gateway.activity().size)
    }

    // A confirmation is a yes, so another app must not be able to tap it through its own window.

    private fun tapInSheet(text: String, flags: Int = 0) {
        val button = hasText(text) and hasClickAction() and isEnabled()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() == 1 }
        val at = compose.onNode(button).fetchSemanticsNode().boundsInWindow.center
        tapInFront(at.x, at.y, flags)
    }

    @Test
    fun aTouchThroughAnotherAppsWindowConfirmsNothing() {
        val confirmed = AtomicInteger()
        val cancelled = AtomicInteger()
        showSheet("Milk", expiresIn = 60_000, confirmed, cancelled)
        tapInSheet("Add to Test", MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        tapInSheet("Don't add", MotionEvent.FLAG_WINDOW_IS_OBSCURED)
        Thread.sleep(300)
        assertEquals("a touch through an overlay confirmed", 0, confirmed.get())
        assertEquals(0, cancelled.get())
    }

    @Test
    fun controlTheSameTouchWithNothingOverItConfirms() {
        val confirmed = AtomicInteger()
        showSheet("Milk", expiresIn = 60_000, confirmed)
        tapInSheet("Add to Test")
        compose.waitUntil(TIMEOUT) { confirmed.get() == 1 }
    }

    @Test
    fun noKeyClosesTheConfirmationThroughItsHandle() {
        val cancelled = AtomicInteger()
        showSheet("Milk", expiresIn = 60_000, cancelled = cancelled)
        // The bar is there to see, and nothing can be done with it: it takes no focus and no click.
        compose.onNode(hasContentDescription("Drag handle")).assertExists()
        assertEquals(0, compose.onAllNodes(hasContentDescription("Drag handle") and hasClickAction()).size())
        assertEquals(0, cancelled.get())
    }

    /** Shows only the confirmation, which allows changes that would take long to make through an app. */
    private fun showSheet(
        text: String,
        expiresIn: Long,
        confirmed: AtomicInteger = AtomicInteger(),
        cancelled: AtomicInteger = AtomicInteger(),
        appName: String = "Test",
        fields: Int = 1,
        conflict: String? = null,
    ) {
        val shown = List(fields) { i ->
            PreviewField("Note $i", before = null, after = PreviewValue(ValueKind.TEXT, text), changed = true)
        }
        val preview = listOf(ChangePreview(ChangeKind.CREATE, "Entry", shown))
        val change = pending(preview, appName, expiresIn).copy(conflict = conflict)
        show(change, { confirmed.incrementAndGet() }, { cancelled.incrementAndGet() })
        waitFor(if (conflict == null) "Add to $appName" else "Close")
    }

    private fun show(change: PendingChange, onConfirm: () -> Unit, onCancel: () -> Unit) {
        launch()
        scenario!!.onActivity { activity ->
            activity.setContent { PlatformTheme { ConfirmSheet(change, onConfirm, onCancel) } }
        }
    }

    private fun pending(preview: List<ChangePreview>, appName: String = "Test", expiresIn: Long = 60_000) =
        PendingChange(
            changeId = "1",
            appId = "1",
            appName = appName,
            tool = UsedTool("Add", ToolProvider.APP),
            changes = emptyList(),
            preview = preview,
            expiresAt = SystemClock.elapsedRealtime() + expiresIn,
            revision = "1",
        )

    private fun colorsOf(node: SemanticsNodeInteraction): Set<Color> {
        val pixels = node.captureToImage().toPixelMap()
        return buildSet {
            for (x in 0 until pixels.width) for (y in 0 until pixels.height) add(pixels[x, y])
        }
    }
}
