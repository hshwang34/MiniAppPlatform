package dev.miniapp.platform.ui.playground

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import dev.miniapp.design.LocalPlatformColors
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.visibleText
import dev.miniapp.design.ProblemCard
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.playground.Trials
import dev.miniapp.platform.playground.about
import dev.miniapp.platform.playground.ideasBeside
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.GalleryPictures
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.PlaygroundArt
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.app.ClockOn
import dev.miniapp.platform.ui.app.Failed
import dev.miniapp.platform.ui.app.Page
import dev.miniapp.platform.ui.app.PageViewModel
import dev.miniapp.platform.ui.open
import dev.miniapp.screens.BrowseActions
import dev.miniapp.screens.BrowseScreen
import dev.miniapp.screens.BrowseState
import dev.miniapp.screens.Frame
import dev.miniapp.screens.ReadyApp
import dev.miniapp.screens.Scrolling
import dev.miniapp.screens.TryScreen
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@HiltViewModel
class PlaygroundViewModel @Inject constructor(private val gateway: Gateway, private val readyApps: ReadyApps, val pictures: GalleryPictures) : PlatformViewModel() {
    private val _ready = MutableStateFlow<List<ReadyApp>?>(null)
    /** Null until they have been read and checked. */
    val ready: StateFlow<List<ReadyApp>?> = _ready.asStateFlow()
    /** What a search looks in, by package ID. */
    var texts = emptyMap<String, String>()
        private set

    init {
        attemptLatest(gateway.version) { read() }
    }

    fun load() = attempt { read() }

    private suspend fun read() {
        dismissProblem()
        val here = gateway.apps().associate { it.packageId to it.versionCode }
        val all = readyApps.all()
        texts = all.associate { it.pkg.manifest.id to it.searched }
        _ready.value = all.map {
            val app = it.pkg.manifest
            ReadyApp(app.id, visibleText(app.name), it.tagline?.let(::visibleText), here[app.id]?.let { mine -> mine < app.versionCode } == true)
        }
    }
}

@Composable
fun PlaygroundScreen(onOpen: (String) -> Unit, onMake: (String) -> Unit, onIdea: (String) -> Unit = {}, model: PlaygroundViewModel = hiltViewModel()) {
    val ready by model.ready.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val problem by model.problem.collectAsStateWithLifecycle()
    // Leaving for another place or for Studio ends the typing, so the keyboard isn't back with this screen.
    val focus = LocalFocusManager.current
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { focus.clearFocus() }
    val apps = ready ?: return Frame("Playground", bar = true) { problem?.let { Scrolling { Failed(it) { model.load() } } } }
    val ideas = ideasBeside(apps.map { it.name })
    val state = if (query.isBlank()) BrowseState("", apps, ideas) else BrowseState(
        query, apps.about(query, { it.name }) { model.texts[it.id].orEmpty() }, ideas.about(query, { it.name }) { "${it.name} ${it.tagline} ${it.words}" },
    )
    BrowseScreen(state, BrowseActions({ query = it }, onOpen, onMake, pick = { onIdea(it.id) }), top = { ProblemCard(problem, model::dismissProblem) }) { id ->
        PlaygroundArt(id, apps.find { it.id == id }?.name.orEmpty(), words = null, named = false, model.pictures)
    }
}

/** An app that isn't installed, or a fresh copy of one that is. */
@HiltViewModel
class TryViewModel @Inject constructor(
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    private val trials: Trials,
) : PageViewModel() {
    private val _name = MutableStateFlow("")
    val name: StateFlow<String> = _name.asStateFlow()
    private val _isNewer = MutableStateFlow(false)
    /** True if this version is newer than the one on the homepage. */
    val isNewer: StateFlow<Boolean> = _isNewer.asStateFlow()
    private val _installed = MutableStateFlow<InstalledApp?>(null)
    /** The same app on the homepage, if it is there. */
    val installed: StateFlow<InstalledApp?> = _installed.asStateFlow()

    override suspend fun prepare(id: String): Prepared {
        val ready = readyApps.find(id) ?: throw Refusal(RefusalCode.APP_NOT_FOUND, "This app isn't here any more.")
        _name.value = visibleText(ready.pkg.manifest.name)
        _installed.value = gateway.apps().find { it.packageId == id }
        _isNewer.value = installed.value?.let { it.versionCode < ready.pkg.manifest.versionCode } == true
        val trial = trials.start(ready.pkg)
        // A web address of its own, so nothing is shared with the installed app or with an earlier try.
        return Prepared(trial.session, trial.folder, profile = "trial", host = "trial-" + UUID.randomUUID(), trial.close)
    }
}

@Composable
fun TryAppScreen(packageId: String, navigation: NavController, add: AddViewModel, model: TryViewModel = hiltViewModel()) {
    val name by model.name.collectAsStateWithLifecycle()
    val installed by model.installed.collectAsStateWithLifecycle()
    val isNewer by model.isNewer.collectAsStateWithLifecycle()
    val problem by add.problem.collectAsStateWithLifecycle()
    val checking by add.checking.collectAsStateWithLifecycle()
    var top by remember { mutableStateOf<Color?>(null) }
    top?.let { ClockOn(it) }
    TryScreen(
        name, onHome = installed != null, isNewer, onAdd = { add.fromPlayground(packageId) },
        onOpen = { installed?.let { navigation.open(AppRoute(it.appId)) } }, ready = name.isNotEmpty(), problem, add::dismissProblem, checking, above = top ?: LocalPlatformColors.current.sheetInset,
    ) { Page(model, packageId, { start, _ -> top = start }) }
}
