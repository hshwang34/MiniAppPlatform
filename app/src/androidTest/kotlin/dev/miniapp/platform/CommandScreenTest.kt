package dev.miniapp.platform

import android.os.SystemClock
import android.view.WindowInsets
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.core.AssistantAccess
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** The Command screen, from choosing a tool to undoing what it saved. */
@RunWith(AndroidJUnit4::class)
class CommandScreenTest : AppOnScreen() {
    /** The only test that types into Command and goes the whole way. The others start at the confirmation. */
    @Test
    fun aTypedEntryIsPreviewedDeclinedConfirmedAndUndone() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(change = true))
        launch()
        openCommand()
        click("Add entry")
        typeInto("Note", "Walk\u200B")
        typeInto("Number", "30")
        clickRun()
        waitFor("Add this to Quick Log?")
        compose.waitUntil(TIMEOUT) { !keyboardVisible() }
        compose.onNodeWithText("Add to Quick Log").assertIsDisplayed()
        compose.onNodeWithText("Don't add").assertIsDisplayed()
        compose.onNodeWithTag("changes").performScrollToNode(hasText("Walk⟦U+200B⟧"))
        // The app's own titles, not its keys.
        compose.onNodeWithTag("changes").performScrollToNode(hasText("Number"))

        click("Don't add")
        waitFor("Not added. Nothing was saved.", scroll = true)
        assertEquals(0, compose.onAllNodesWithText("Add to Quick Log").size())
        assertEquals(0, gateway.activity().size)

        // What was typed is still there.
        clickRun()
        approve("Add to Quick Log")
        waitFor("Added to Quick Log. You can undo this in Activity.", scroll = true)
        assertEquals(1, gateway.activity().size)

        click("Activity")
        waitFor("Added Entry “Walk⟦U+200B⟧”")
        waitFor("Tool from Quick Log: Add entry")
        click("Undo")
        withTimeout(TIMEOUT) { while (gateway.activity().single().undoneAt == null) delay(50) }
        waitFor("Undone")
    }

    @Test
    fun aSavedItemIsFoundChangedAndDeleted() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(read = true, change = true))
        fixtures.save(gateway, quickLog, "entry", arguments("note" to "Walk\u200B", "value" to 30))
        launch()
        openCommand()
        waitFor("Basic tools")
        waitFor("Tools from Quick Log")

        find()
        // The characters that the app hid are visible here too.
        waitFor("Walk⟦U+200B⟧", scroll = true)
        clickBelow("Change")
        typeInto("Number", "45")
        clickRun()
        approve("Change in Quick Log")
        waitFor("Changed in Quick Log. You can undo this in Activity.", scroll = true)

        find()
        waitFor("45", scroll = true)
        clickBelow("Delete")
        clickRun()
        approve("Delete from Quick Log")
        waitFor("Deleted from Quick Log. You can undo this in Activity.", scroll = true)

        find()
        waitFor("Found nothing.", scroll = true)
        assertEquals(3, gateway.activity(quickLog.appId).size)
    }

    @Test
    fun aBasicToolSaysThatItIsOne() = runBlocking<Unit> {
        val probe = install("probe-app")
        gateway.setAssistantAccess(probe.appId, AssistantAccess(change = true))
        launch()
        openCommand()
        click("Add Entry")
        typeInto("note", "Walk")
        typeInto("value", "30")
        clickRun()
        waitFor("Basic tool: Add Entry")
        approve("Add to Probe")
        waitFor("Added to Probe. You can undo this in Activity.", scroll = true)
        click("Activity")
        waitFor("Basic tool: Add Entry")
    }

    @Test
    fun theNextPageIsForgottenByTheNextRun() = runBlocking<Unit> {
        val quickLog = install("quick-log")
        gateway.setAssistantAccess(quickLog.appId, AssistantAccess(read = true))
        val entries = List(3) { arguments("note" to "Walk $it", "value" to it) }
        fixtures.save(gateway, quickLog, "entry", *entries.toTypedArray())
        launch()
        openCommand()
        click("Find Entry")
        typeInto("Most results", "2")
        clickRun()
        waitFor("Found 2 items. There are more.", scroll = true)
        clickBelow("Next page")
        waitFor("Found 1 item.", scroll = true)
        waitFor("Walk 0", scroll = true)

        clickRun()
        waitFor("Found 2 items. There are more.", scroll = true)
        waitFor("Walk 2", scroll = true)
        waitFor("Next page", scroll = true)
        typeInto("Note contains", "1")
        assertThrows(AssertionError::class.java) {
            compose.onNodeWithTag("command").performScrollToNode(hasText("Next page"))
        }
        clickRun()
        waitFor("Found 1 item.", scroll = true)
        waitFor("Walk 1", scroll = true)
    }

    @Test
    fun aHugeItemIsShortened() = runBlocking<Unit> {
        val probe = install("probe-app")
        gateway.setAssistantAccess(probe.appId, AssistantAccess(read = true))
        val fields = (1..2_000).map { "extra$it" to "x" }.toTypedArray()
        val huge = arguments("note" to "n".repeat(400), "value" to 1, *fields)
        fixtures.save(gateway, probe, "entry", huge)
        launch()
        openCommand()
        find()
        waitFor("100 more characters are not shown.", scroll = true)
        waitFor("1990 more fields are not shown.", scroll = true)
    }

    @Test
    fun aHangingToolIsExplained() = runBlocking<Unit> {
        val probe = install("probe-app")
        gateway.setAssistantAccess(probe.appId, AssistantAccess(change = true))
        launch()
        openCommand()
        click("stage_then_hang")
        clickRun()
        waitFor("Probe took too long and was stopped. Nothing was saved.", scroll = true)
    }

    @Test
    fun anAppThatCantBeReadKeepsNoOtherOutOfCommand() = runBlocking<Unit> {
        fillBoard(listOf("Broken"))
        install("quick-log")
        launch()
        openCommand()
        waitFor("Quick Log")
        waitFor("Add entry", scroll = true)
        assertEquals(0, compose.onAllNodesWithText("Broken").size())
    }

    /** It is far down in Settings. */
    private fun openCommand() {
        click("You")
        click("Settings")
        waitFor("Command")
        compose.onNode(hasText("Command") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    /**
     * Run is the last thing in view, where the bar floats over the screen, and the keyboard of the field before may
     * still be up. A touch aimed at it can land on what lies over it, so it is pressed by its action, as Command is.
     */
    private fun clickRun() {
        val run = hasText("Run") and hasClickAction() and isEnabled()
        compose.onNodeWithTag("command").performScrollToNode(hasText("Run") and hasClickAction())
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(run).size() > 0 }
        compose.onNode(run).performSemanticsAction(SemanticsActions.OnClick)
    }

    /** Clicks something further down the Command screen. */
    private fun clickBelow(text: String) {
        val button = hasText(text) and hasClickAction()
        standsStill(button)
        click(text)
    }

    /**
     * Scrolls to a button, and waits until it is in full view and has stopped moving, with the keyboard. A tap on a
     * list that still scrolls only stops the scrolling. The keyboard can also open after the scrolling and cover the
     * button, which then stands still where nobody can tap it. A person scrolls again.
     */
    private fun standsStill(button: SemanticsMatcher) {
        var seen: Pair<androidx.compose.ui.geometry.Rect, Int?>? = null
        var since = 0L
        try {
            compose.waitUntil(TIMEOUT) {
                compose.onNodeWithTag("command").performScrollToNode(button)
                val hidden =
                    compose.onNode(button).fetchSemanticsNode().let { it.boundsInWindow.height < it.size.height - 1 }
                if (hidden) compose.onNode(button).performScrollTo()
                val now = compose.onNode(button).fetchSemanticsNode().boundsInWindow to keyboardHeight()
                val at = android.os.SystemClock.uptimeMillis()
                if (hidden || now != seen) {
                    seen = now
                    since = at
                }
                at - since >= STILL_MILLIS
            }
        } catch (e: ComposeTimeoutException) {
            throw AssertionError(
                "The button never stood still. Last at ${seen?.first}, keyboard ${seen?.second} px high",
                e,
            )
        }
    }

    private fun keyboardHeight(): Int? {
        var height: Int? = null
        scenario?.onActivity {
            height = it.window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom
        }
        return height
    }

    private fun typeInto(label: String, text: String) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNodeWithTag("command").performScrollToNode(field)
        compose.onNode(field).performTextInput(text)
    }

    /** Runs the platform's find tool, whose choice is at the top of the screen. */
    private fun find() {
        compose.onNodeWithTag("command").performScrollToIndex(0)
        click("Find Entry")
        clickRun()
    }

    private fun keyboardVisible(): Boolean {
        var visible = false
        scenario!!.onActivity {
            visible = ViewCompat.getRootWindowInsets(it.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        return visible
    }
}
