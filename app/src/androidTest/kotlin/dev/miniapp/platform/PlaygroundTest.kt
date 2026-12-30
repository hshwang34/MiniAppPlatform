package dev.miniapp.platform

import android.content.Context
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.ScreenBridge
import dev.miniapp.core.testing.FakePageLoad
import dev.miniapp.core.visibleText
import dev.miniapp.platform.playground.Ready
import dev.miniapp.platform.playground.ideasBeside
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Finding, trying and adding an app, and the first launch. It uses the packages in gallery/, which are real apps. */
@RunWith(AndroidJUnit4::class)
class PlaygroundTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val fixtures = TestPlatform()
    private val context: Context = fixtures.context
    private val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    private val gateway = app.gateway()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun removeEverything() = runBlocking<Unit> {
        app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") }
        firstLaunchIsDone(context, true)
    }

    @After
    fun close() {
        scenario?.close()
        firstLaunchIsDone(context, true)
        fixtures.close()
    }

    @Test
    fun anAppIsTriedWithoutKeepingAnythingAndAddedOnlyAfterTheQuestion() = runBlocking<Unit> {
        val ready = aReadyApp()
        val name = visibleText(ready.pkg.manifest.name)
        launch()
        click("Playground")
        click(name)
        waitFor("Nothing you do here is kept.")
        // Waiting this way also moves the clock of the screen, which shows the page only once it has loaded.
        compose.waitUntil(TIMEOUT) { runBlocking { pageText() }.isNotBlank() }
        assertEquals("trying installs nothing", 0, gateway.apps().size)

        click("Add to Home")
        waitForPart("New app from the Playground.")
        assertEquals("asking installs nothing", 0, gateway.apps().size)
        click("Not now")
        compose.waitUntil(TIMEOUT) { count("Install $name?") == 0 }
        assertEquals("no installs nothing", 0, gateway.apps().size)

        click("Add to Home")
        waitFor("Install $name?")
        repeat(6) { compose.onNodeWithTag("package").performTouchInput { swipeUp(durationMillis = 100) } }
        click("Install")
        waitForTile(name)
        waitFor("The assistant can't use $name until you allow it.")
        val added = gateway.apps().single()
        assertEquals(ready.pkg.manifest.id, added.packageId)
        assertEquals("the assistant's access starts off", AssistantAccess(), gateway.assistantAccess(added.appId))
        click("Choose access")
        waitFor("What the assistant can do")
        assertEquals("looking at the choices allows nothing", AssistantAccess(), gateway.assistantAccess(added.appId))
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitForTile(name)
        // Nothing was allowed, so it is still true and still said.
        waitFor("The assistant can't use $name until you allow it.")
        gateway.setAssistantAccess(added.appId, AssistantAccess(read = true))
        compose.waitUntil(TIMEOUT) { count("The assistant can't use $name until you allow it.") == 0 }
    }

    /** Studio installs through its own screen, and the person comes to the homepage later. */
    @Test
    fun anAppFromStudioIsIntroducedOnTheHomepage() = runBlocking<Unit> {
        val installed = app.installer().install(fixtures.reader.read(fixtures.packageOf("quick-log").inputStream())).app
        launch()
        waitFor("The assistant can't use Quick Log until you allow it.")
        assertEquals("nothing is allowed by itself", AssistantAccess(), gateway.assistantAccess(installed.appId))
        click("Choose access")
        waitFor("What the assistant can do")
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Nothing saved yet")
        // It leaves when the person closes it, or once access is given.
        waitFor("The assistant can't use Quick Log until you allow it.")
        click("Close")
        compose.waitUntil(TIMEOUT) { count("The assistant can't use Quick Log until you allow it.") == 0 }
    }

    @Test
    fun aCardHasANameAndATaglineAndNeverTheSentence() = runBlocking<Unit> {
        val ready = app.readyApps().all().firstOrNull { it.tagline != null && it.words != null }
        assumeTrue("No app in gallery/ has both", ready != null)
        launch()
        click("Playground")
        waitFor(visibleText(ready!!.tagline!!))
        assertEquals(0, compose.onAllNodes(hasText("“", substring = true)).size())
        assertEquals(0, compose.onAllNodes(hasText(ready.words!!.substringBefore('.'), substring = true)).size())
    }

    /** The box opens from the magnifier. Back closes it and brings everything back, and only then leaves the place. */
    @Test
    fun theSearchOpensFromTheMagnifierAndBackClosesIt() {
        val name = runBlocking { visibleText(aReadyApp().pkg.manifest.name) }
        launch()
        click("Playground")
        waitFor(name)
        assertEquals("the box is closed at first", 0, compose.onAllNodes(hasSetTextAction()).size())
        click("Find or describe an app")
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasSetTextAction()).size() == 1 }
        compose.onNode(hasSetTextAction()).performTextInput("zzqx")
        waitFor("Nothing fits yet.")
        waitFor("Make “zzqx”")
        assertEquals(0, count(name))
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor(name)
        assertEquals(0, compose.onAllNodes(hasSetTextAction()).size())
    }

    @Test
    fun anOlderAppIsUpdatedOnlyAfterTheQuestion() = runBlocking<Unit> {
        val ready = aReadyApp()
        val name = visibleText(ready.pkg.manifest.name)
        val mine = gateway.install(ready.pkg)
        app.database().useWriterConnection { it.executeSQL("UPDATE apps SET versionCode = 0") }
        launch()
        click("Playground")
        waitFor("A new version of yours")
        click(name)
        waitFor("A new version to try. Updating keeps what you saved.")
        click("Update yours")
        waitFor("Update $name?")
        assertEquals("asking changes nothing", 0, gateway.apps().single().versionCode)
        repeat(6) { compose.onNodeWithTag("package").performTouchInput { swipeUp(durationMillis = 100) } }
        click("Update")
        compose.waitUntil(TIMEOUT) {
            runBlocking { gateway.apps() }.single().versionCode == ready.pkg.manifest.versionCode
        }
        assertEquals("it is the same app, so its data stays", mine.appId, gateway.apps().single().appId)
        waitForTile(name)
        assertEquals(
            "an update is nothing new to the assistant",
            0,
            count("The assistant can't use $name until you allow it."),
        )
    }

    @Test
    fun aTrialIsApartFromEverythingAndLeavesNothing() = runBlocking<Unit> {
        val pkg = fixtures.reader.read(fixtures.packageOf("quick-log").inputStream())
        val mine = gateway.install(pkg)
        fixtures.save(gateway, mine, "entry", arguments("note" to "Mine", "value" to 1))
        val trials = app.trials()
        val trial = trials.start(pkg)
        val found = ScreenBridge(trial.session).onMessage(
            """{"jsonrpc":"2.0","id":1,"method":"records/list","params":{"type":"entry"}}""",
        ).orEmpty()
        assertTrue(found, "Mine" !in found)
        assertTrue(trial.folder.exists())
        trial.close()
        withTimeout(TIMEOUT) { while (File(context.filesDir, "trials").list().orEmpty().isNotEmpty()) delay(50) }
        assertEquals(1, gateway.board().single().savedItems)
        assertEquals("the trial isn't in the history", 1, gateway.activity().size)
    }

    @Test
    fun aTrialGetsMadeUpAnswersAndAsksSendsAndSchedulesNothing() = runBlocking<Unit> {
        val manifest = BlocksTest.manifest("Run planner", BlocksTest.RECORDS, BlocksTest.WEATHER, BlocksTest.WEB)
        val trial = app.trials().start(fixtures.read(manifest))
        try {
            val bridge = ScreenBridge(trial.session)
            suspend fun send(load: FakePageLoad, method: String, params: String) =
                bridge.onMessage("""{"jsonrpc":"2.0","id":1,"method":"$method","params":$params}""", load).orEmpty()
            suspend fun FakePageLoad.late() = withTimeout(TIMEOUT) {
                while (posted.isEmpty()) delay(20)
                posted.single()
            }

            // A listed service answers at once with the answer packed with the catalog. With the app's real outside,
            // the question would open here and the call would wait for it.
            val weather = FakePageLoad()
            val first = send(weather, "blocks/call", BlocksTest.FORECAST)
            assertTrue(first, "\"result\"" in first)
            val answer = weather.late()
            assertTrue(answer, "\"result\"" in answer && "\"error\"" !in answer)
            assertNull("the trial asked the person", app.asker().open.value)

            // An address of its own stays off, and nobody is asked.
            val web = FakePageLoad()
            val own = send(web, "web/get", """{"url":"${BlocksTest.ADDRESS}fixtures"}""")
            val refused = if ("\"error\"" in own) own else web.late()
            assertTrue(refused, "ACCESS_OFF" in refused)
            assertNull(app.asker().open.value)

            // And a notification is refused as switched off, so Android is given nothing to show later.
            val set =
                send(
                    FakePageLoad(),
                    "notifications/set",
                    """{"id":"a","text":"Rain today","at":"${java.time.LocalDate.now().plusDays(2)}T08:00","repeat":"none"}""",
                )
            assertTrue(set, "ACCESS_OFF" in set)
        } finally {
            trial.close()
        }
        // Nothing of it reached the real gateway.
        assertTrue(gateway.apps().none { it.name == "Run planner" })
    }

    @Test
    fun theFirstLaunchLeadsToARealAppAndShowsOnlyOnce() = runBlocking<Unit> {
        val ready = aReadyApp()
        val name = visibleText(ready.pkg.manifest.name)
        firstLaunchIsDone(context, false)
        launch()
        waitFor("Every app starts as a sentence")
        click("Look around")
        waitFor("Tap one you like")
        // It drifts, so it is opened as a screen reader would.
        compose.onNode(hasContentDescription("$name, ready to try", substring = true)).performSemanticsAction(
            SemanticsActions.OnClick,
        )
        waitFor("Nothing you do here is kept.")
        click("Add to Home")
        waitFor("Install $name?")
        repeat(6) { compose.onNodeWithTag("package").performTouchInput { swipeUp(durationMillis = 100) } }
        click("Install")
        waitFor("Is something missing?")
        click("To Home")
        waitForTile(name)
        assertEquals("one thing at a time", 0, count("The assistant can't use $name until you allow it."))
        scenario!!.close()
        app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") }
        launch()
        waitFor("Nothing here yet")
        assertEquals(0, count("Every app starts as a sentence"))
    }

    @Test
    fun anIdeaIsNeverShownAsAnApp() {
        firstLaunchIsDone(context, false)
        launch()
        click("Look around")
        val field = hasSetTextAction()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(field).size() == 1 }
        // Only its exact name opens something from the field. Anything else is the person's own sentence.
        val idea = runBlocking { ideasBeside(app.readyApps().all().map { it.pkg.manifest.name }).first().name }
        compose.onNode(field).performTextInput(idea)
        compose.onNode(field).performImeAction()
        waitForPart("An idea:")
        compose.onNode(hasText("Make it") and hasClickAction()).assertIsDisplayed()
        assertEquals(0, count("Try it"))
        click("Skip")
        waitFor("Nothing here yet")
    }

    @Test
    fun whatIsTypedIsWhatIsMade() {
        firstLaunchIsDone(context, false)
        launch()
        click("Look around")
        val field = hasSetTextAction()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(field).size() == 1 }
        compose.onNode(field).performTextInput("count my walks")
        compose.onNode(field).performImeAction()
        waitFor("Let's make yours")
        assertEquals(
            "no prepared idea takes the place of the words",
            0,
            compose.onAllNodes(hasText("An idea:", substring = true)).size(),
        )
        click("Keep looking")
        waitFor("Tap one you like")
        compose.onNode(field).assertTextContains("count my walks")
        click("Go on")
        waitFor("Let's make yours")
        click("Skip")
        waitFor("Nothing here yet")
    }

    @Test
    fun backLeadsOutOfTheFirstLaunch() {
        MainActivity.forgetStudio()
        firstLaunchIsDone(context, false)
        launch()
        click("Look around")
        waitFor("Tap one you like")
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Every app starts as a sentence")
        scenario!!.onActivity {
            assertTrue("Android's own Back is next", !it.onBackPressedDispatcher.hasEnabledCallbacks())
        }
    }

    @Test
    fun backOnAPlaceThatStudioOpenedLeavesForThePhonesHomeScreen() {
        MainActivity.forgetStudio()
        firstLaunchIsDone(context, true)
        launch(
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_PLACE).putExtra(
                MainActivity.EXTRA_PLACE,
                "HOME",
            ),
        )
        waitFor("Nothing here yet")
        // Studio's task may lie under this one, so Android's own Back would show Studio. The app asks for the
        // phone's home screen by name instead.
        scenario!!.onActivity {
            assertTrue("the app's own Back is next", it.onBackPressedDispatcher.hasEnabledCallbacks())
        }
        scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(TIMEOUT) { scenario!!.state == Lifecycle.State.CREATED }
        MainActivity.forgetStudio()
    }

    @Test
    fun someoneWithAppsIsNotNew() = runBlocking<Unit> {
        gateway.install(fixtures.reader.read(fixtures.packageOf("quick-log").inputStream()))
        firstLaunchIsDone(context, false)
        launch()
        waitFor("Quick Log")
        assertEquals(0, count("Every app starts as a sentence"))
    }

    @Test
    fun theCompanionCanOnlyOpenAPlace() {
        launch(
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_PLACE).putExtra(
                MainActivity.EXTRA_PLACE,
                "YOU",
            ),
        )
        waitFor("No apps made yet")
        scenario!!.close()
        launch(
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_PLACE).putExtra(
                MainActivity.EXTRA_PLACE,
                "SETTINGS",
            ),
        )
        waitFor("The assistant")
        scenario!!.close()
        launch(
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_PLACE).putExtra(
                MainActivity.EXTRA_PLACE,
                "anything",
            ),
        )
        waitFor("Nothing here yet")
    }

    private suspend fun aReadyApp(): Ready {
        val first = app.readyApps().all().firstOrNull()
        assumeTrue("There are no signed packages in gallery/", first != null)
        return first!!
    }

    private fun launch(intent: Intent = Intent(context, MainActivity::class.java)) {
        scenario = ActivityScenario.launch(intent)
    }

    private fun click(text: String) {
        val button = (hasText(text) or hasContentDescription(text)) and hasClickAction() and isEnabled()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() > 0 }
        compose.onNode(button).performClick()
    }

    private fun waitFor(text: String) = compose.waitUntil(TIMEOUT) { count(text) > 0 }

    /** An app on Home. Only its tile can be held, and the words under its name are the app's own. */
    private fun waitForTile(name: String) = compose.waitUntil(TIMEOUT) {
        compose.onAllNodes(hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).size() == 1
    }

    private fun waitForPart(text: String) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(hasText(text, substring = true)).size() > 0 }

    private fun count(text: String) = compose.onAllNodes(hasText(text)).size()

    private fun SemanticsNodeInteractionCollection.size() = fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private suspend fun pageText(): String {
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        return page?.run("document.body ? document.body.innerText : ''").orEmpty().trim('"')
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
