package dev.miniapp.studio

import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.screens.Place
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.ScriptedBuilder
import dev.miniapp.studio.connection.Step
import java.io.File
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses Studio as a person would, with an older builder that starts with a plan and layouts. */
@RunWith(AndroidJUnit4::class)
class StudioScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var host: StudioHost? = null

    private fun show(host: StudioHost = StudioHost(compose)) = host.also {
        this.host = it
        it.show()
    }

    @After
    fun close() {
        host?.close()
    }

    @Test
    fun fromASentenceToAnInstalledAppAndAChange() = with(show()) {
        waitFor("Demo. Answers are prepared.")
        say("My whole year as one picture")
        waitFor("What it assumed")
        waitFor("Pick a layout")
        assertEquals(emptyList<Int>(), installer.asked)
        tap("Twelve small months")
        tap("Use this layout")
        waitFor("You picked a layout: Twelve small months")

        waitFor("Version 1. Built and checked. Not installed yet.")
        // What it keeps and what the assistant could do are said once, by the platform.
        waitFor("Next, MiniApps shows what it keeps and what it may do.")
        assertFalse(shows("What it would keep on this phone"))
        assertFalse(shows("What the assistant could do"))
        assertEquals("the platform is asked only after Approve", emptyList<Int>(), installer.asked)
        // The platform's own question follows at once. Its answer, which is yes here, is what installs.
        tap("Approve")
        waitFor("It's ready")
        // The name is the platform's, not the one the builder gave.
        waitFor("Open Checked name")
        waitFor("Version 1 is on this phone")
        assertEquals(listOf(1), installer.asked)

        say("Add a note to each day")
        waitFor("turns off the assistant's access")
        tap("Approve")
        waitFor("Version 2 is on this phone")
        waitFor("the assistant's access is off")
        assertEquals(listOf(1, 2), installer.asked)
        tap("Open Checked name")
        compose.waitUntil(StudioHost.TIMEOUT) { installer.opened.isNotEmpty() }
        assertEquals(listOf(ScriptedBuilder.APP_ID), installer.opened)
        // It never asks what else is on the phone.
        assertEquals(setOf(ScriptedBuilder.APP_ID), installer.askedAbout)
    }

    @Test
    fun anAppThatWasRemovedCanBeInstalledAgain() = with(show()) {
        make("My year")
        installer.apps = emptyList()
        tap("Open Checked name")
        waitFor("Ready to install")
        assertEquals(emptyList<String>(), installer.opened)
    }

    /** Approving in the open chat hands the app to the platform, which then asks. */
    private fun StudioHost.approve() {
        say("My year")
        tap("Use this layout")
        tap("Approve")
    }

    @Test
    fun sayingNoToThePlatformLeavesTheAppReadyToInstall() = with(show()) {
        installer.answer = { InstallOutcome.Declined }
        approve()
        compose.waitUntil(StudioHost.TIMEOUT) { installer.asked.size == 1 }
        // It is not asked a second time by itself. From here on the button is the way.
        waitFor("Ready to install")
        Thread.sleep(500)
        assertEquals(listOf(1), installer.asked)
        tap("Install")
        compose.waitUntil(StudioHost.TIMEOUT) { installer.asked.size == 2 }
        assertFalse(shows("It's ready"))
    }

    @Test
    fun anAppApprovedInAnEarlierVisitWaitsForTheInstallButton() = with(show()) {
        // The platform can't be asked, so the first try fails and the app is still to be installed.
        installer.answers = false
        approve()
        waitFor("MiniApps didn't answer. Nothing was installed.")
        installer.answers = true
        restart()
        waitFor("Ready to install")
        Thread.sleep(500)
        assertEquals("opening the chat again asks nothing", emptyList<Int>(), installer.asked)
        tap("Install")
        waitFor("It's ready")
        assertEquals(listOf(1), installer.asked)
    }

    @Test
    fun aDraftThatCouldNotBeSignedCanBeApprovedAgain() = with(
        show(StudioHost(compose) { ScriptedBuilder(it, { null }, kotlin.time.Duration.parse("30ms")) }),
    ) {
        say("My year")
        tap("Use this layout")
        tap("Approve")
        waitFor("couldn't sign the app")
        waitFor("Approve")
        assertEquals(emptyList<Int>(), installer.asked)
    }

    @Test
    fun aRefusedPackageSaysWhy() = with(show()) {
        installer.answer = { InstallOutcome.Refused("This package is not signed by anyone you trust.") }
        approve()
        waitFor("not signed by anyone you trust")
        assertFalse(shows("It's ready"))
    }

    @Test
    fun aPlatformThatStoppedIsAskedWhatHappened() = with(show()) {
        val works = installer.answer
        installer.answer = { error("The platform stopped") }
        approve()
        waitFor("Check Home before you try again")
        installer.answer = {
            works(it)
            error("It stopped after installing")
        }
        tap("Install")
        waitFor("Open Checked name")
        waitFor("Version 1 is on this phone")
        Unit
    }

    @Test
    fun nothingIsHandedOverWhileThePlatformCantBeAsked() = with(show()) {
        installer.answers = false
        approve()
        waitFor("MiniApps didn't answer. Nothing was installed.")
        assertEquals(emptyList<Int>(), installer.asked)
        installer.answers = true
        tap("Install")
        waitFor("It's ready")
        Unit
    }

    @Test
    fun replacingAnAppFromElsewhereIsSaidFirst() = with(show()) {
        // An older one. The same version or a newer one would have nothing to replace it with.
        installer.apps = listOf(InstalledApp(ScriptedBuilder.APP_ID, "My other app", 0))
        approve()
        waitFor("My other app, version 0, is on this phone and didn't come from this chat")
        assertEquals(emptyList<Int>(), installer.asked)
        tap("Replace")
        waitFor("It's ready")
        assertEquals(listOf(1), installer.asked)
    }

    @Test
    fun anAppThatIsAlreadyOnThePhoneIsOnlyOpened() = with(show()) {
        installer.apps = listOf(InstalledApp(ScriptedBuilder.APP_ID, "My other app", 1))
        approve()
        waitFor("Already on this phone.")
        assertFalse("nothing asks to install or replace", shows("Replace") || shows("Ready to install"))
        assertEquals("the platform is never asked to install it", emptyList<Int>(), installer.asked)
        tap("Open My other app")
        compose.waitUntil(StudioHost.TIMEOUT) { installer.opened == listOf(ScriptedBuilder.APP_ID) }
        waitFor("Already on this phone.")
        // The list of chats says the same, and so does the chat when it is opened again.
        assertEquals("Already on this phone", projects().single().status)
        restart()
        waitFor("Already on this phone.")
        assertFalse(shows("Ready to install"))
    }

    @Test
    fun theNewestReplyIsInViewAfterTheFirstDrawingArrived() = with(
        show(StudioHost(compose) { ScriptedBuilder(it, { null }, kotlin.time.Duration.parse("30ms"), designs = true) }),
    ) {
        say("My whole year as one picture")
        tap("Every evening")
        waitFor("Which one is closest?")
        tap("Start with this")
        // Not scrolled to by the test: the talk itself has to keep its newest words in view while the drawings above
        // it unfold.
        val reply = hasText("Your year in color. Tap today to open it.")
        compose.waitUntil(StudioHost.TIMEOUT) { compose.onAllNodes(reply).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(StudioHost.TIMEOUT) {
            compose.waitForIdle()
            runCatching { compose.onNode(reply).assertIsDisplayed() }.isSuccess
        }
        compose.onNode(hasText("Make today stand out") and hasClickAction()).assertIsDisplayed()
        // It stays there once everything has come to rest.
        Thread.sleep(1_000)
        compose.onNode(reply).assertIsDisplayed()
        compose.onNode(hasText("Make today stand out") and hasClickAction()).assertIsDisplayed()
        Unit
    }

    @Test
    fun theStartScreenListsAnAppAgainOnceItIsNoLongerInstalled() = with(StudioHost(compose)) {
        host = this
        show(home = true)
        tap("Try the demo")
        make("My year")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("What do you want to make?")
        assertFalse("a finished app is on Home, not here", shows("Drafts"))

        // Removed in the platform meanwhile.
        installer.apps = emptyList()
        restart()
        // The row carries the app's name by now, so it is found by its state.
        tap("Demo. Ready to install")
        waitFor("Ready to install")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Demo. Ready to install")
        // The other places are the platform's.
        compose.onNode(hasText("Home") and hasClickAction()).performClick()
        compose.waitUntil(StudioHost.TIMEOUT) { places == listOf(Place.HOME) }
    }

    @Test
    fun aChatIsRemovedFromTheStartAfterALongPressAndAYes() = with(StudioHost(compose)) {
        host = this
        show(home = true)
        tap("Try the demo")
        say("My year")
        waitFor("Pick a layout")
        compose.onNodeWithContentDescription("Back").performClick()
        waitFor("Drafts")
        val row = hasText("My year") and hasClickAction()
        compose.onNode(row).performTouchInput { longClick() }
        waitFor("Remove this chat?")
        waitFor("“My year”: its words and drawings go.")
        assertFalse(
            "nothing was installed from it",
            shows("“My year”: its words and drawings go. The installed app stays."),
        )
        tap("Keep")
        compose.waitUntil(StudioHost.TIMEOUT) { !shows("Remove this chat?") }
        assertEquals(1, projects().size)

        compose.onNode(row).performTouchInput { longClick() }
        tap("Remove")
        compose.waitUntil(StudioHost.TIMEOUT) { projects().isEmpty() && !shows("Drafts") }
        assertTrue("the start is still there", shows("Try the demo"))
    }

    @Test
    fun makeAgainLeavesAChatThatIsUnderWayAndClosesAFinishedOne() = with(StudioHost(compose)) {
        host = this
        show(home = true)
        tap("Try the demo")
        say("My year")
        waitFor("Pick a layout")
        again()
        Thread.sleep(500)
        assertTrue("the chat is still open", shows("Pick a layout"))
        assertFalse(shows("Try the demo"))

        tap("Use this layout")
        tap("Approve")
        waitFor("It's ready")
        again()
        waitFor("Try the demo")
        assertFalse("Make lists only what is still being made", shows("Checked name"))
        Unit
    }

    @Test
    fun changeOnHomeOpensTheChatTheAppWasMadeIn() = with(StudioHost(compose)) {
        host = this
        show(home = true)
        tap("Try the demo")
        say("My year")
        waitFor("Pick a layout")
        tap("Use this layout")
        tap("Approve")
        waitFor("It's ready")
        again()
        waitFor("Try the demo")

        change(installedApps.single().packageId, "Checked name")
        waitFor("It's ready")
        assertFalse(shows("Try the demo"))
        Unit
    }

    @Test
    fun changeForAnAppWithoutAChatSaysSoOnTheStart() = with(StudioHost(compose)) {
        host = this
        show(home = true)
        change("dev.miniapp.none", "Tea Timer")
        waitFor("Tea Timer has no chat on this phone, so it can't be changed here.")
        tap("OK")
        compose.waitUntil(StudioHost.TIMEOUT) {
            !shows("Tea Timer has no chat on this phone, so it can't be changed here.")
        }
        assertTrue("the start is still there", shows("Try the demo"))
    }

    @Test
    fun anImpossibleRequestOffersTheClosestVersion(): Unit = with(show()) {
        say("Use the camera to find the colour")
        waitFor("Apps can't use the camera yet.")
        compose.onNode(hasText("Do this") and hasClickAction()).assertIsNotEnabled()
        tap("Make the closest version")
        tap("Do this")
        waitFor("Pick a layout")
    }

    @Test
    fun aFailedCheckAsksOneQuestion() = with(show()) {
        say("Use tiny squares")
        tap("Use this layout")
        waitFor("Days are too small to tap.")
        tap("Tap a month, then a day")
        tap("Do this")
        waitFor("Approve")
        Unit
    }

    @Test
    fun aDraftCanBeRefused() = with(show()) {
        say("My year")
        tap("Use this layout")
        tap("Discard")
        waitFor("The draft is gone.")
        Unit
    }

    @Test
    fun stoppingSaysWhatHappened() = with(
        show(StudioHost(compose) { ScriptedBuilder(it, { null }, kotlin.time.Duration.parse("3s")) }),
    ) {
        say("My year")
        tap("Stop")
        waitFor("You stopped this. Nothing new was made.")
        Unit
    }

    @Test
    fun aLostConnectionContinuesByItself() = with(show()) {
        say("I am in a tunnel")
        tap("Use this layout")
        waitFor("Can't reach your computer")
        waitFor("Approve")
        compose.waitUntil(StudioHost.TIMEOUT) { !shows("Can't reach your computer") }
    }

    @Test
    fun everythingIsThereAfterARestart() = with(show()) {
        type("My year")
        Thread.sleep(600) // Words are saved shortly after the last key.
        restart()
        compose.waitUntil(StudioHost.TIMEOUT) { runCatching { typed() }.getOrNull() == "My year" }
        assertFalse(shows("Sending"))
        compose.onNodeWithContentDescription("Send").performClick()
        waitFor("Pick a layout")
        restart()
        waitFor("Pick a layout")
        waitFor("My year")
        tap("Use this layout")
        waitFor("Approve")
        Unit
    }

    @Test
    fun nothingCanBeSentWithoutWords() = with(show()) {
        waitFor("What do you want to make?")
        compose.onNodeWithContentDescription("Send").assertDoesNotExist()
        type("   ")
        compose.onNodeWithContentDescription("Send").assertDoesNotExist()
        type("My year")
        compose.onNodeWithContentDescription("Send").assertIsEnabled()
        Unit
    }

    /** Says one thing and then stays open. */
    private class Saying(real: BuilderConnection, private val text: String) : BuilderConnection by real {
        override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> = flow {
            onOpen()
            if (after == 0) emit(BuilderEvent.Said(1, Step.STOPPED, BuilderEvent.Speaker.AGENT, text))
            awaitCancellation()
        }
    }

    @Test
    fun theBuildersWordsAreOnlyWords() = with(
        show(StudioHost(compose) { Saying(ScriptedBuilder(it, { null }), "<b>Pay</b>\u202E https://example.com") }),
    ) {
        say("My year")
        waitFor("Demo")
        val words = waitFor("<b>Pay</b>⟦U+202E⟧ https://example.com")
        compose.waitUntil(StudioHost.TIMEOUT) { runCatching { words.assertIsDisplayed() }.isSuccess }
        assertFalse(words.fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
    }

    /** Ends the first try with [reason], as the builder on a computer does. After that the computer may be [gone]. */
    private class Stopping(
        real: BuilderConnection,
        private val reason: BuilderEvent.StopReason,
        private val text: String,
        private val gone: Boolean,
    ) : BuilderConnection by real {
        override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> = flow {
            onOpen()
            if (after == 0) emit(BuilderEvent.Stopped(1, Step.STOPPED, reason, text))
            if (gone) throw BuilderProblem.Unreachable("Gone")
            awaitCancellation()
        }
    }

    private fun stopping(reason: BuilderEvent.StopReason, text: String, gone: Boolean = false) =
        show(StudioHost(compose) { Stopping(ScriptedBuilder(it, { null }), reason, text, gone) }).also {
            it.say("My year")
            it.waitFor(text)
        }

    private fun canWrite() = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun afterAFailureAMessageGoesOn() =
        with(stopping(BuilderEvent.StopReason.FAILED, "Something went wrong. Nothing was installed.")) {
            waitFor("Write a message to go on.")
            assertTrue(canWrite())
        }

    @Test
    fun afterAnAttemptThatTookTooLongAMessageGoesOn() =
        with(stopping(BuilderEvent.StopReason.LIMIT, "This took too many steps, so I stopped. Nothing was installed.")) {
            waitFor("Write a message to go on.")
            assertTrue(canWrite())
        }

    @Test
    fun anInterruptionSaysOnceHowToGoOn() = with(
        stopping(
            BuilderEvent.StopReason.INTERRUPTED,
            "The computer stopped before this was finished. Send a message to go on.",
        ),
    ) {
        assertFalse(shows("Write a message to go on."))
        assertTrue(canWrite())
    }

    @Test
    fun anAppThatHasUsedUpItsLimitOffersNothingThatFails() = with(
        stopping(BuilderEvent.StopReason.LIMIT, "This app has reached its limit of $20. Nothing more was made."),
    ) {
        waitFor("This app can't be changed anymore.")
        assertFalse(shows("Write a message to go on."))
        assertFalse(canWrite())
    }

    @Test
    fun anAppThatHasUsedUpItsLimitStillSaysThatTheComputerIsGone() = with(
        stopping(
            BuilderEvent.StopReason.LIMIT,
            "This app has reached its limit of $20. Nothing more was made.",
            gone = true,
        ),
    ) {
        waitFor("Can't reach your computer.")
        assertFalse(canWrite())
    }

    @Test
    fun theBuildersPicturesDoNothing() = with(show()) {
        say("My year")
        waitFor("Pick a layout")
        tap("Use this layout")
        waitFor("Approve")
        val picture = hasContentDescription("Picture: The whole year", substring = true)
        // It is loaded after its card is there.
        compose.waitUntil(StudioHost.TIMEOUT) { compose.onAllNodes(picture).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(picture).performScrollTo().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        Unit
    }

    @Test
    fun largeTextKeepsEveryAction() = with(show(StudioHost(compose, fontScale = 2f))) {
        make("My year")
        type("Larger squares")
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        assertEquals(listOf(1), installer.asked)
    }

    @Test
    fun everyActionIsLargeEnough() = with(show()) {
        say("My year")
        waitFor("Pick a layout")
        val least = with(compose.density) { 48f * density - 1 }
        for (node in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            // What is scrolled out of view has no touch bounds, but still its own size.
            val touch = node.touchBoundsInRoot
            val width = maxOf(touch.width, node.size.width.toFloat())
            val height = maxOf(touch.height, node.size.height.toFloat())
            assertTrue("${node.config}", width >= least && height >= least)
        }
    }

    @Test
    fun theKeyboardStaysWhileSomeoneTypes() = with(show()) {
        type("My year")
        compose.waitUntil(StudioHost.TIMEOUT) { isKeyboardOpen() }
        // It used to close again a moment after it opened.
        repeat(10) {
            Thread.sleep(100)
            compose.onNode(hasSetTextAction()).assertIsFocused()
        }
        assertTrue(isKeyboardOpen())
    }

    private fun isKeyboardOpen() = compose.runOnUiThread {
        compose.activity.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime())
    }

    @Test
    fun sendingMakesRoomForTheAnswer() = with(show()) {
        type("My year")
        compose.onNode(hasSetTextAction()).assertIsFocused()
        send()
        compose.waitUntil(StudioHost.TIMEOUT) {
            runCatching { compose.onNode(hasSetTextAction()).assertIsNotFocused() }.isSuccess
        }
        waitFor("Pick a layout")
        Unit
    }

    @Test
    fun theFirstLayoutIsSelected() = with(show()) {
        say("My year")
        waitFor("Pick a layout")
        compose.onNode(hasText("A column for each month") and hasClickAction()).assertIsSelected()
        compose.onNodeWithTag("thread").assertIsDisplayed()
        Unit
    }

    @Test
    fun withoutABuilderItSaysSo() {
        show(StudioHost(compose) { null })
        assertTrue(host!!.shows("This version can't connect to a computer"))
    }
}
