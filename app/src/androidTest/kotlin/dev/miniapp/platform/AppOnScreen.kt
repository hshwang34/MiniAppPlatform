package dev.miniapp.platform

import android.content.Intent
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.webkit.WebView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.EntryPointAccessors
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Tile
import dev.miniapp.core.TileSize
import dev.miniapp.platform.data.RoomStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule

/**
 * Uses the app as a person would. The app is real, except that the test installs the packages. Here is what the tests of
 * every screen share.
 */
abstract class AppOnScreen {
    @get:Rule
    val compose = createEmptyComposeRule()

    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val fixtures = TestPlatform()
    protected val context = fixtures.context
    protected val app = EntryPointAccessors.fromApplication(context, TestAccess::class.java)
    protected val gateway = app.gateway()
    protected var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun removeEverything() = runBlocking<Unit> {
        app.database().useWriterConnection { it.executeSQL("DELETE FROM apps") }
        firstLaunchIsDone(context, true)
    }

    @After
    fun close() {
        scenario?.close()
        fixtures.close()
    }

    protected suspend fun install(name: String): InstalledApp =
        gateway.install(fixtures.reader.read(fixtures.packageOf(name).inputStream()))

    /** Only names, because the board shows an app without running it. */
    protected suspend fun fillBoard(names: List<String> = BOARD) = RoomStore(app.database()).transaction { tx ->
        for (name in names) {
            tx.putApp(InstalledApp(name, "test.$name", name, "1", 1, "r1", "s", "{}", 0))
        }
        tx.setTiles(names.mapIndexed { i, name -> Tile(name, if (i == 0) TileSize.WIDE else TileSize.SMALL) })
    }

    protected suspend fun tiles() = gateway.board().map { it.app.name to it.size }

    protected fun launch(intent: Intent = Intent(context, MainActivity::class.java)) {
        scenario = ActivityScenario.launch(intent)
    }

    /** Runs with a phone-wide setting and always puts the old one back. */
    protected fun withSetting(set: String, reset: String, test: () -> Unit) {
        shell(set)
        try {
            test()
        } finally {
            shell(reset)
        }
    }

    protected fun shell(command: String): String = instrumentation.uiAutomation.executeShellCommand(command)
        .let { ParcelFileDescriptor.AutoCloseInputStream(it) }.use { it.readBytes().decodeToString().trim() }

    /** @param text what the button says, or what a screen reader says for an icon. */
    protected fun click(text: String) {
        val button = (hasText(text) or hasContentDescription(text)) and hasClickAction() and isEnabled()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() > 0 }
        compose.onNode(button).performClick()
    }

    /** The screen under the sheet can have a button with the same words. */
    protected fun clickInSheet(text: String) {
        val button = hasText(text) and hasClickAction() and isEnabled() and hasAnyAncestor(hasTestTag("remove"))
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(button).size() > 0 }
        compose.onNode(button).performClick()
    }

    protected fun waitForButton(description: String) = compose.waitUntil(TIMEOUT) {
        compose.onAllNodes(hasContentDescription(description) and hasClickAction()).size() == 1
    }

    /** The approve button works only after the end of the preview has been on screen. */
    protected fun approve(button: String) {
        waitFor(button)
        readToTheEnd()
        click(button)
    }

    protected fun readToTheEnd() =
        repeat(12) { compose.onNodeWithTag("changes").performTouchInput { swipeUp(durationMillis = 100) } }

    /** @param scroll also looks further down the Command screen, whose list only makes the rows in view. */
    protected fun waitFor(text: String, scroll: Boolean = false) = try {
        compose.waitUntil(TIMEOUT) {
            if (scroll) try {
                compose.onNodeWithTag("command").performScrollToNode(hasText(text))
            } catch (_: AssertionError) {
                // Not there yet.
            }
            compose.onAllNodesWithText(text).size() > 0
        }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("\"$text\" never came. ${keyboard()}. On the screen: ${onScreen(scroll)}", e)
    }

    protected fun keyboard(): String {
        var words = "No activity"
        scenario?.onActivity {
            val height = it.window.decorView.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom
            words = "Keyboard $height px high, window ${if (it.hasWindowFocus()) "has" else "without"} focus"
        }
        return words
    }

    /** Every text there is, for the message of a test that fails. */
    protected fun onScreen(scroll: Boolean): List<String> {
        fun texts() = compose.onAllNodes(
            SemanticsMatcher("has any text") { node ->
                SemanticsProperties.Text in node.config || SemanticsProperties.EditableText in node.config
            },
        ).fetchSemanticsNodes(atLeastOneRootRequired = false).map { node ->
            (
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map {
                    it.text
                } + listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.let { "[${it.text}]" })
                ).joinToString(
                " ",
            )
        }
        if (!scroll) return texts()
        val list = compose.onNodeWithTag("command")
        list.performScrollToIndex(0)
        val top = texts()
        repeat(6) { list.performTouchInput { swipeUp(durationMillis = 100) } }
        return (top + texts()).distinct()
    }

    protected fun waitForPart(text: String) = compose.waitUntil(TIMEOUT) {
        compose.onAllNodesWithText(text, substring = true).size() > 0
    }

    protected fun SemanticsNodeInteractionCollection.size() = fetchSemanticsNodes(atLeastOneRootRequired = false).size

    /** Waiting this way also moves the clock of the screen. Without it a tapped tile never gets to open its app. */
    protected fun waitForPage(ready: suspend () -> Boolean) = compose.waitUntil(20_000) { runBlocking { ready() } }

    protected suspend fun pageText() = inPage("document.body ? document.body.textContent : ''")

    protected suspend fun inPage(script: String): String {
        var page: WebView? = null
        scenario!!.onActivity { page = it.window.decorView.findWebView() }
        return page?.run(script).orEmpty()
    }

    protected fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }

    protected companion object {
        const val TIMEOUT = 20_000L
        /** About twenty frames. Shorter than a person's own wait before a tap. */
        const val STILL_MILLIS = 300L
        val BOARD = listOf("Life in Pixels", "Sound Diary", "Closet Agent for Every Season and Trip")
    }
}
