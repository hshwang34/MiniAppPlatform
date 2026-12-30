package dev.miniapp.studio

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.studio.connection.DoorAnswer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PairingScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val tokens = FakeTokens()
    private lateinit var door: FakeDoor
    private var host: StudioHost? = null

    private fun show(fontScale: Float = 1f) = StudioHost(
        compose,
        fontScale,
        pair = { builder -> Pairing(FakeDoor(builder).also { door = it }, tokens) },
    ).also {
        host = it
        it.show(home = true)
    }

    @After
    fun close() {
        host?.close()
    }

    private fun StudioHost.enter(code: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(code)
        tap("Connect")
    }

    private fun back() = compose.onNodeWithContentDescription("Back").performClick()

    @Test
    fun fromNotPairedToARealApp() = with(show()) {
        tap("Connect your computer")
        waitFor("then enter the code it shows")
        // The steps are there for whoever needs them, and closed until then.
        val steps = compose.onNode(hasText("Setup steps") and hasClickAction())
        assertFalse(shows("turn on USB debugging"))
        steps.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        tap("Setup steps")
        waitFor("turn on USB debugging")
        for (fact in listOf("makes only a prepared app", "lets that computer control this phone")) waitFor(fact)
        steps.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        tap("Setup steps")
        compose.waitUntil(StudioHost.TIMEOUT) { !shows("turn on USB debugging") }
        compose.onNode(hasText("Connect") and hasClickAction()).assertIsNotEnabled()
        enter("first-oj")
        waitFor("It has a typing mistake.")
        assertEquals(0, door.checks)
        enter("other-ok")
        waitFor("Enter the code your computer shows now. The one you entered was not sent.")
        assertNull(tokens.kept)
        enter("first-ok")
        waitFor("Studio can make apps now.")
        back()
        waitFor("Paired with your computer")
        assertFalse(shows("Try the demo"))
        say("My year")
        waitFor("Pick a layout")
        assertFalse(shows("not real AI"))
    }

    @Test
    fun aComputerThatIsNotThereIsExplained() = with(show()) {
        tap("Connect your computer")
        door.instead = DoorAnswer.NotFound
        enter("first-ok")
        waitFor("Nothing answers yet.")
        tap("Setup steps")
        waitFor("Connect this phone to the computer with a USB cable.")
        val steps = listOf("npm run setup", "node ../tools/keygen.mjs", "npm run serve", "makes only a prepared app")
        for (first in steps) waitFor(first)
        door.instead = DoorAnswer.SomethingElse
        enter("first-ok")
        waitFor("Something else answered, so your code was not sent.")
        assertNull(tokens.kept)
    }

    @Test
    fun aCheckInProgressIsShown() = with(show()) {
        tap("Connect your computer")
        door.answers.value = false
        enter("first-ok")
        waitFor("It must prove it knows the code")
        compose.onNode(hasText("Connect") and hasClickAction()).assertIsNotEnabled()
        door.answers.value = true
        waitFor("Studio can make apps now.")
        Unit
    }

    @Test
    fun aNewCodeIsAskedForAndNothingIsLost() {
        tokens.kept = known("first-ok")
        with(show()) {
            door.code = "second-ok"
            say("My year")
            waitFor("Not paired with your computer.")
            tap("Pair")
            waitFor("Pair your computer again")
            enter("second-ok")
            waitFor("Studio can make apps now.")
            back()
            waitFor("Pick a layout")
            Unit
        }
    }

    @Test
    fun unpairingStopsUsingTheComputer() {
        tokens.kept = known("first-ok")
        with(show(fontScale = 2f)) {
            waitFor("Paired with your computer")
            compose.onNodeWithContentDescription("Your computer and pairing").performClick()
            tap("Unpair")
            waitFor("Connect your computer")
            compose.waitUntil(StudioHost.TIMEOUT) { tokens.kept == null }
            back()
            waitFor("Try the demo")
            assertTrue(
                "there is nowhere to write",
                compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty(),
            )
        }
    }

    @Test
    fun theDemoIsMarkedAndStaysADemoAfterPairing() = with(show()) {
        tap("Try the demo")
        waitFor("Demo. Answers are prepared.")
        say("My year")
        waitFor("Pick a layout")
        back()
        waitFor("Demo. ")
        tap("Connect your computer")
        enter("first-ok")
        waitFor("Studio can make apps now.")
        back()
        tap("My year")
        waitFor("Demo. Answers are prepared.")
        Unit
    }
}
