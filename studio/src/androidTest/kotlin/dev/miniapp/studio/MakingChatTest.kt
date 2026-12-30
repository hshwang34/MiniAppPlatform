package dev.miniapp.studio

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.ScriptedBuilder
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Shapes an app in the making chat: questions, ideas, a drawing, changes, older versions, and only then a build. */
@RunWith(AndroidJUnit4::class)
class MakingChatTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var host: StudioHost? = null

    private fun chat(fontScale: Float = 1f, slow: Boolean = false, dark: Boolean = false) =
        StudioHost(compose, fontScale, dark) { folder ->
            ScriptedBuilder(
                folder,
                { "package $it".encodeToByteArray() },
                if (slow) 3.seconds else 30.milliseconds,
                designs = true,
            )
        }.also {
            host = it
            it.show()
        }

    @After
    fun close() {
        host?.close()
    }

    private fun StudioHost.toTheDrawing() {
        say("My whole year as one picture")
        tap("Every evening")
        waitFor("Which one is closest?")
        tap("Start with this")
        waitFor("Your year in color.")
    }

    private fun events() = host!!.projects().single().events

    private inline fun <reified T : BuilderEvent> count() = events().count { it is T }

    private fun waitForVersions(count: Int) =
        compose.waitUntil(StudioHost.TIMEOUT) { count<BuilderEvent.Draft>() == count }

    private fun act(description: String) {
        val node = hasContentDescription(description, substring = true) and hasClickAction()
        compose.waitUntil(StudioHost.TIMEOUT) { compose.onAllNodes(node).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(node).performSemanticsAction(SemanticsActions.OnClick)
    }

    /** No text may keep the black that Compose uses where a screen doesn't say its color. */
    private fun assertReadableInTheDark(where: String) {
        val unreadable =
            compose.onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            )
                .fetchSemanticsNodes().filter { node ->
                    val found = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
                    found.any {
                        it.layoutInput.style.color.let { color -> color == Color.Unspecified || color == Color.Black }
                    }
                }
        assertEquals(where, emptyList<Any>(), unreadable.map { it.config.getOrNull(SemanticsProperties.Text) })
    }

    @Test
    fun everyLineCanBeReadInTheDark() = with(chat(dark = true)) {
        toTheDrawing()
        assertReadableInTheDark("the talk and the drawing")
        tap("Finish")
        waitFor("Shall I build it?")
        assertReadableInTheDark("the check before building")
        tap("Build it")
        waitFor("Approve")
        assertReadableInTheDark("the finished app")
    }

    @Test
    fun nothingIsBuiltBeforeBuildItAndNothingInstalledWithoutThePlatform() = with(chat()) {
        toTheDrawing()
        waitFor("Tell me if a guess is wrong.")
        tap("Finish")
        waitFor("Shall I build it?")
        assertEquals(
            "asking for the check isn't something the person said",
            1,
            events().count { it is BuilderEvent.Said && it.from == BuilderEvent.Speaker.PERSON },
        )
        assertEquals(0, count<BuilderEvent.Preview>())
        tap("Not yet")
        waitFor("You wanted to change more before building.")
        assertEquals(0, count<BuilderEvent.Preview>())

        tap("Finish")
        tap("Build it")
        waitFor("Approve")
        assertEquals(0, count<BuilderEvent.Ready>())
        assertEquals(emptyList<Int>(), installer.asked)
        // Approving here is what hands the app to the platform. Its question, answered with yes, installs it.
        tap("Approve")
        waitFor("It's ready")
        assertEquals(listOf(1), installer.asked)
    }

    @Test
    fun aSecondRunOfTheDemoSaysBeforeTheBuildThatItsAppIsAlreadyOnThePhone() = with(chat()) {
        // As an earlier demo chat left it.
        installer.apps = listOf(InstalledApp(ScriptedBuilder.APP_ID, "Practice year", 1))
        toTheDrawing()
        tap("Finish")
        waitFor("Practice year is already on this phone. Building it again changes nothing.")
        assertFalse(shows("Build it") || shows("Not yet"))
        tap("Open Practice year")
        compose.waitUntil(StudioHost.TIMEOUT) { installer.opened == listOf(ScriptedBuilder.APP_ID) }
        assertEquals(0, count<BuilderEvent.Preview>())
        // Building is still possible, and ends where this said it would.
        tap("Build anyway")
        tap("Approve")
        waitFor("Already on this phone.")
        assertEquals("the platform is never asked to install it", emptyList<Int>(), installer.asked)
        assertEquals("Already on this phone", host!!.projects().single().status)
    }

    @Test
    fun aTapSaysWhichPartTheNextWordsAreAbout() = with(chat()) {
        toTheDrawing()
        act("Your year")
        act("Part 1 of 2 on Your year")
        waitFor("A part of Your year")
        say("Larger squares")
        waitForVersions(2)
        val said = events().filterIsInstance<BuilderEvent.Said>().last { it.from == BuilderEvent.Speaker.PERSON }
        assertEquals("v1", said.about?.version)
        assertEquals("year", said.about?.screen)
        assertTrue(said.about?.part != null)
    }

    @Test
    fun anOlderVersionCanBeChanged() = with(chat()) {
        toTheDrawing()
        tap("Make today stand out")
        waitForVersions(2)
        act("Drawing 1")
        waitFor("Your next words change this one")
        say("Go on from here")
        waitForVersions(3)
        assertEquals("v1", events().filterIsInstance<BuilderEvent.Draft>().last().from)
        compose.waitUntil(StudioHost.TIMEOUT) { !shows("Your next words change this one") }
    }

    @Test
    fun aStopLeavesTheDrawing() = with(chat(slow = true)) {
        say("My year")
        tap("Stop")
        waitFor("You stopped this. Nothing new was made.")
        Unit
    }

    @Test
    fun largeTextKeepsTheTalkAndEveryAction() = with(chat(fontScale = 2f)) {
        toTheDrawing()
        type("Larger squares")
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("")
        tap("Finish")
        tap("Build it")
        tap("Approve")
        waitFor("It's ready")
        Unit
    }

    private fun start() = StudioHost(
        compose,
        pair = { builder -> Pairing(FakeDoor(builder), FakeTokens(known("first-ok"))) },
        connect = { ScriptedBuilder(it, { null }, 30.milliseconds, designs = true) },
    ).also {
        host = it
        it.show(home = true)
    }

    private fun waitForTyped(words: String) =
        compose.waitUntil(StudioHost.TIMEOUT) { runCatching { host!!.typed() }.getOrNull() == words }

    @Test
    fun wordsFromThePlatformAreFilledInAndNeverSent() = with(start()) {
        waitFor("What do you want to make?")
        suggest("Count my tea")
        waitForTyped("Count my tea")
        Thread.sleep(1_000)
        assertTrue("nothing was sent", projects().all { it.serverId == null && it.outbox.isEmpty() })
        send()
        compose.waitUntil(StudioHost.TIMEOUT) { projects().singleOrNull()?.serverId != null }
    }

    @Test
    fun wordsFromThePlatformNeverReplaceWhatSomeoneIsWriting() = with(start()) {
        waitFor("What do you want to make?")
        type("My own idea")
        suggest("Count my tea")
        waitFor("Your own words are still here.")
        assertEquals("My own idea", typed())
        tap("Keep mine")
        compose.waitUntil(StudioHost.TIMEOUT) { !shows("Your own words are still here.") }
        assertEquals("My own idea", typed())
        suggest("Count my tea")
        tap("Use it")
        waitForTyped("Count my tea")
        assertFalse(shows("Your own words are still here."))
    }

    @Test
    fun wordsFromThePlatformOpenTheStart() = with(start()) {
        waitFor("What do you want to make?")
        say("My year")
        waitFor("When would you fill it in?")
        suggest("Count my tea")
        waitForTyped("Count my tea")
        compose.onNode(hasSetTextAction()).performTextReplacement("")
        waitFor("Drafts")
        Unit
    }
}
