package dev.miniapp.studio

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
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

/** Uses Studio as a person would, with the scripted builder. */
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
        waitFor("Practice builder.")
        say("My whole year as one picture")
        waitFor("What it assumed")
        waitFor("Pick a layout")
        assertEquals(emptyList<Int>(), installer.installed)
        tap("Twelve small months")
        tap("Use this layout")
        waitFor("You picked a layout: Twelve small months")

        waitFor("What it would keep on this phone")
        waitFor("What the assistant could do, if you allow it")
        tap("Approve this draft")
        tap("Check and install")
        // The question uses the name from the signed package, not the one the builder gave.
        waitFor("Install Checked name?")
        assertEquals(emptyList<Int>(), installer.installed)
        tap("Install Checked name")
        waitFor("It's ready")
        assertEquals(listOf(1), installer.installed)

        say("Add a note to each day")
        waitFor("turn off the assistant's access")
        tap("Approve this draft")
        tap("Check and install")
        tap("Update Checked name")
        waitFor("version 2, is on this phone")
        waitFor("The assistant's access was turned off")
        assertEquals(listOf(1, 2), installer.installed)
        tap("Open Checked name")
        assertEquals(listOf("app-1"), opened)
    }

    @Test
    fun closingTheQuestionInstallsNothing() = with(show()) {
        say("My year")
        tap("Use this layout")
        tap("Approve this draft")
        tap("Check and install")
        tap("Not now")
        waitFor("Check and install")
        assertEquals(emptyList<Int>(), installer.installed)
    }

    @Test
    fun aRefusedPackageSaysWhy() = with(show()) {
        installer.refuses = true
        say("My year")
        tap("Use this layout")
        tap("Approve this draft")
        tap("Check and install")
        waitFor("not signed by anyone you trust")
        assertFalse(shows("Install Checked name"))
    }

    @Test
    fun aPackageOtherThanTheApprovedOneIsRefused() = with(show()) {
        installer.packageId = "dev.miniapp.other"
        say("My year")
        tap("Use this layout")
        tap("Approve this draft")
        tap("Check and install")
        waitFor("not the app you approved")
        assertFalse(shows("Install Checked name"))
    }

    @Test
    fun replacingAnAppFromElsewhereIsSaid() = with(show()) {
        installer.replaces = "someone-elses-app"
        say("My year")
        tap("Use this layout")
        tap("Approve this draft")
        tap("Check and install")
        waitFor("wasn't installed from this conversation")
        waitFor("Add day (changes what you saved)")
        assertEquals(emptyList<Int>(), installer.installed)
    }

    @Test
    fun anImpossibleRequestOffersTheClosestVersion() = with(show()) {
        say("Use the camera to find the colour")
        waitFor("Mini-apps can't use the camera yet.")
        compose.onNode(hasText("Do it this way") and hasClickAction()).assertIsNotEnabled()
        tap("Make the closest version")
        tap("Do it this way")
        waitFor("Pick a layout")
    }

    @Test
    fun aFailedCheckAsksOneQuestion() = with(show()) {
        say("Use tiny squares")
        tap("Use this layout")
        waitFor("Days are too small to tap.")
        tap("Tap a month, then a day")
        tap("Do it this way")
        waitFor("Approve this draft")
        Unit
    }

    @Test
    fun aDraftCanBeRefused() = with(show()) {
        say("My year")
        tap("Use this layout")
        tap("Don't keep it")
        waitFor("The draft is gone.")
        Unit
    }

    @Test
    fun stoppingSaysWhatHappened() = with(
        show(StudioHost(compose) { ScriptedBuilder(it, { null }, kotlin.time.Duration.parse("3s")) }),
    ) {
        say("My year")
        tap("Stop building")
        waitFor("You stopped this. Nothing new was made.")
        Unit
    }

    @Test
    fun aLostConnectionContinuesByItself() = with(show()) {
        say("I am in a tunnel")
        tap("Use this layout")
        waitFor("Can't reach your computer")
        waitFor("Approve this draft")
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
        waitFor("Approve this draft")
        Unit
    }

    @Test
    fun nothingCanBeSentWithoutWords() = with(show()) {
        waitFor("What do you want to make?")
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
        type("   ")
        compose.onNodeWithContentDescription("Send").assertIsNotEnabled()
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
        waitFor("Builder")
        val words = waitFor("<b>Pay</b>⟦U+202E⟧ https://example.com")
        words.assertIsDisplayed()
        assertFalse(words.fetchSemanticsNode().config.contains(SemanticsActions.OnClick))
    }

    @Test
    fun theBuildersPicturesDoNothing() = with(show()) {
        say("My year")
        waitFor("Pick a layout")
        tap("Use this layout")
        waitFor("Approve this draft")
        compose.onNode(hasContentDescription("Picture from the builder: The whole year", substring = true))
            .performScrollTo().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        Unit
    }

    @Test
    fun largeTextKeepsEveryAction() = with(show(StudioHost(compose, fontScale = 2f))) {
        make("My year")
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        assertEquals(listOf(1), installer.installed)
    }

    @Test
    fun everyActionIsLargeEnough() = with(show()) {
        say("My year")
        waitFor("Pick a layout")
        val least = with(compose.density) { 48f * density - 1 }
        for (node in compose.onAllNodes(hasClickAction()).fetchSemanticsNodes()) {
            val size = node.touchBoundsInRoot
            assertTrue("${node.config}", size.width >= least && size.height >= least)
        }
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
        assertTrue(host!!.shows("Studio isn't connected to a computer yet"))
    }
}
