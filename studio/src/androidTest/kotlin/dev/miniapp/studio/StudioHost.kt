package dev.miniapp.studio

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.design.PlatformTheme
import dev.miniapp.screens.Place
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.ScriptedBuilder
import java.io.Closeable
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Stands in for the platform: its checks, its question to the person and its list of apps. */
class FakeInstaller : AppInstaller {
    var answer: (FinishedApp) -> InstallOutcome = { app ->
        val updates = apps.any { it.packageId == app.packageId }
        val installed = InstalledApp(app.packageId, "Checked name", app.version)
        apps = apps.filter { it.packageId != app.packageId } + installed
        InstallOutcome.Installed(installed, assistantAccessTurnedOff = updates)
    }
    var apps = emptyList<InstalledApp>()
    var answers = true
    val asked = mutableListOf<Int>()

    /** Every package that Studio asked about. */
    val askedAbout = mutableSetOf<String>()
    val opened = mutableListOf<String>()

    override suspend fun installed(packageId: String): InstalledApp? {
        check(answers) { "The platform can't be asked" }
        askedAbout += packageId
        return apps.find { it.packageId == packageId }
    }

    override suspend fun open(packageId: String) =
        apps.any { it.packageId == packageId }.also { if (it) opened += packageId }

    override suspend fun install(app: FinishedApp): InstallOutcome {
        check(app.bytes.decodeToString() == "package ${app.version}")
        asked += app.version
        return answer(app)
    }
}

/** Hears what a test tells it to. */
internal class FakeDictation : Dictation {
    override val state = MutableStateFlow<DictationState>(DictationState.Off)
    override var service: SpeechService? = SpeechService.ON_DEVICE
    override var allowed = true
    private var onWords: ((String) -> Unit)? = null

    override fun start(onWords: (String) -> Unit) {
        this.onWords = onWords
        state.value =
            if (service == null) DictationState.Problem(DictationProblem.NO_SERVICE) else DictationState.Listening()
    }

    fun hear(words: String) {
        state.value = DictationState.Listening(words)
    }

    override fun stop() {
        val words = (state.value as DictationState.Listening).words
        state.value = DictationState.Off
        onWords?.invoke(words)
    }

    override fun leave() {
        if (state.value is DictationState.Listening) stop()
    }

    override fun refused() {
        state.value = DictationState.Problem(DictationProblem.REFUSED)
    }

    override fun dismissProblem() {
        state.value = DictationState.Off
    }
}

/** Answers for the system's own screens, which a test can't tap: the photo picker and the permission question. */
class SystemAnswers : ActivityResultRegistryOwner {
    var photos = emptyList<Uri>()
    var microphone = false
    var asked = 0

    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            val answer: Any = when (contract) {
                is PickMultipleVisualMedia -> photos
                is RequestPermission -> microphone.also { asked++ }
                else -> error("Not expected: $contract")
            }
            dispatchResult(requestCode, answer)
        }
    }
}

/** Shows Studio as an app would, and can start it again as if the process had ended. */
class StudioHost(
    private val compose: AndroidComposeTestRule<*, ComponentActivity>,
    private val fontScale: Float = 1f,
    private val dark: Boolean = false,
    private val pair: ((BuilderConnection) -> Pairing)? = null,
    private val connect: (File) -> BuilderConnection? = { folder ->
        ScriptedBuilder(folder, { "package $it".encodeToByteArray() }, 30.milliseconds)
    },
) : Closeable {
    private val folder = File(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "studio-${UUID.randomUUID()}",
    )
    val installer = FakeInstaller()
    internal val dictation = FakeDictation()
    val system = SystemAnswers()

    private inner class Session : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
        val studio = connect(File(folder, "builder")).let { builder ->
            Studio(folder, builder?.let { pair?.invoke(it) }, builder, installer).also { it.dictation = { dictation } }
        }
    }

    private var session by mutableStateOf(Session())
    private val key = ProjectStore.newKey(demo = true)
    /** Where the person went from the bar. */
    val places = mutableListOf<Place>()

    /** @param home true to begin at the list of projects, as the online part does. */
    fun show(home: Boolean = false) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, fontScale),
            LocalConfiguration provides Configuration(LocalConfiguration.current).apply {
                if (dark) uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES
            },
            LocalActivityResultRegistryOwner provides system,
        ) {
            PlatformTheme {
                key(session) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides session) {
                        if (home) StudioApp(session.studio, onPlace = { places += it })
                        else StudioScreen(session.studio, key, onBack = {}, onPair = {})
                    }
                }
            }
        }
    }

    /** As the online part does with what the person typed or picked in the platform. */
    fun suggest(words: String) = compose.runOnUiThread { session.studio.suggest(words) }

    /** As the online part does when the person taps Make in the platform while Studio is still open. */
    fun again() = compose.runOnUiThread { session.studio.again() }

    /** As the companion app does when the person chooses Change for an app on Home. */
    fun change(packageId: String, name: String) = compose.runOnUiThread { session.studio.change(packageId, name) }

    /** What the platform has on the phone. */
    val installedApps get() = installer.apps

    /** What Studio keeps for all projects. */
    internal fun projects() = runBlocking { session.studio.store.all.first() }

    fun restart() = compose.runOnUiThread {
        session.viewModelStore.clear()
        session = Session()
    }

    fun waitFor(text: String): SemanticsNodeInteraction {
        compose.waitUntil(TIMEOUT) {
            try {
                compose.onNodeWithTag("thread").performScrollToNode(hasText(text, substring = true))
                true
            } catch (_: AssertionError) {
                compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        return compose.onAllNodesWithText(text, substring = true)[0]
    }

    fun shows(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** The keyboard and new messages move things, and a tap on something that moves hits what comes after it. */
    private fun SemanticsNodeInteraction.tapOnceStill() {
        compose.waitUntil(TIMEOUT) { runCatching { assertIsEnabled() }.isSuccess }
        if (runCatching { assert(hasAnyAncestor(hasScrollAction())) }.isSuccess) performScrollTo()
        var before: Rect? = null
        compose.waitUntil(TIMEOUT) {
            Thread.sleep(100)
            val now = fetchSemanticsNode().boundsInRoot
            (now == before && !now.isEmpty).also { before = now }
        }
        performClick()
    }

    /** Waits until the button can be used, then taps it. */
    fun tap(text: String) {
        waitFor(text)
        compose.onNode(hasText(text) and hasClickAction()).tapOnceStill()
    }

    fun type(text: String) = compose.onNode(hasSetTextAction()).performTextInput(text)

    fun typed(): String = compose.onNode(hasSetTextAction()).fetchSemanticsNode()
        .config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    fun send() = compose.onNodeWithContentDescription("Send").tapOnceStill()

    fun say(text: String) {
        type(text)
        send()
    }

    /** To the point where the app is installed. Approving in the open chat is enough to be asked by the platform. */
    fun make(text: String) {
        say(text)
        tap("Use this layout")
        tap("Approve")
        waitFor("It's ready")
    }

    override fun close() {
        folder.deleteRecursively()
    }

    companion object {
        const val TIMEOUT = 15_000L
    }
}
