package dev.miniapp.studio

import androidx.activity.ComponentActivity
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
import dev.miniapp.studio.connection.PairingToken
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        compose, fontScale, pair = { builder -> Pairing(FakeDoor(builder).also { door = it }, tokens) },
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
        waitFor("It shows a pairing code.")
        compose.onNode(hasText("Connect") and hasClickAction()).assertIsNotEnabled()
        enter("first-oj")
        waitFor("There is a typing mistake in it.")
        assertEquals(0, door.checks)
        enter("other-ok")
        waitFor("Enter the code that it shows now. The one you entered was not sent.")
        assertNull(tokens.kept)
        enter("first-ok")
        waitFor("Studio can make apps with your computer.")
        back()
        waitFor("Paired with your computer")
        assertFalse(shows("Try the demo"))
        tap("Make an app")
        say("My year")
        waitFor("Pick a layout")
        assertFalse(shows("not real AI"))
    }

    @Test
    fun aComputerThatIsNotThereIsExplained() = with(show()) {
        tap("Connect your computer")
        door.instead = DoorAnswer.NOT_FOUND
        enter("first-ok")
        waitFor("Check that the builder is running")
        door.instead = DoorAnswer.SOMETHING_ELSE
        enter("first-ok")
        waitFor("Something else answered, so your code was not sent.")
        assertNull(tokens.kept)
    }

    @Test
    fun aCheckInProgressIsShown() = with(show()) {
        tap("Connect your computer")
        door.answers.value = false
        enter("first-ok")
        waitFor("It has to prove that it knows the code")
        compose.onNode(hasText("Connect") and hasClickAction()).assertIsNotEnabled()
        door.answers.value = true
        waitFor("Studio can make apps with your computer.")
        Unit
    }

    @Test
    fun aNewCodeIsAskedForAndNothingIsLost() {
        tokens.kept = PairingToken("first-ok")
        with(show()) {
            tap("Make an app")
            door.code = "second-ok"
            say("My year")
            waitFor("This phone isn't paired with your computer.")
            tap("Pair")
            waitFor("Your computer has a new code")
            enter("second-ok")
            waitFor("Studio can make apps with your computer.")
            back()
            waitFor("Pick a layout")
            Unit
        }
    }

    @Test
    fun unpairingStopsUsingTheComputer() {
        tokens.kept = PairingToken("first-ok")
        with(show(fontScale = 2f)) {
            waitFor("Paired with your computer")
            compose.onNodeWithContentDescription("Your computer and pairing").performClick()
            tap("Unpair this phone")
            waitFor("Connect your computer")
            compose.waitUntil(StudioHost.TIMEOUT) { tokens.kept == null }
            back()
            waitFor("Try the demo")
            assertFalse(shows("Make an app"))
        }
    }

    @Test
    fun theDemoIsMarkedAndStaysADemoAfterPairing() = with(show()) {
        tap("Try the demo")
        waitFor("Demo, not real AI")
        say("My year")
        waitFor("Pick a layout")
        back()
        waitFor("Demo. ")
        tap("Connect your computer")
        enter("first-ok")
        waitFor("Studio can make apps with your computer.")
        back()
        tap("My year")
        waitFor("Demo, not real AI")
        Unit
    }
}
