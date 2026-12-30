package dev.miniapp.platform.ui.playground

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalFocusManager
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Gateway
import dev.miniapp.core.visibleText
import dev.miniapp.design.ProblemCard
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.playground.about
import dev.miniapp.platform.playground.ideasBeside
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.app.Failed
import dev.miniapp.platform.ui.playground.GalleryPictures
import dev.miniapp.platform.ui.playground.PlaygroundArt
import dev.miniapp.screens.BrowseActions
import dev.miniapp.screens.BrowseScreen
import dev.miniapp.screens.BrowseState
import dev.miniapp.screens.Frame
import dev.miniapp.screens.ReadyApp
import dev.miniapp.screens.Scrolling
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@HiltViewModel
class PlaygroundViewModel @Inject constructor(
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    val pictures: GalleryPictures,
) : PlatformViewModel() {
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
            ReadyApp(
                app.id,
                visibleText(app.name),
                it.tagline?.let(::visibleText),
                here[app.id]?.let { mine -> mine < app.versionCode } == true,
            )
        }
    }
}

@Composable
fun PlaygroundScreen(
    onOpen: (String) -> Unit,
    onMake: (String) -> Unit,
    onIdea: (String) -> Unit = {},
    model: PlaygroundViewModel = hiltViewModel(),
) {
    val ready by model.ready.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val problem by model.problem.collectAsStateWithLifecycle()
    // Leaving for another place or for Studio ends the typing, so the keyboard isn't back with this screen.
    val focus = LocalFocusManager.current
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { focus.clearFocus() }
    val apps = ready ?: return Frame("Playground", bar = true) {
        problem?.let { Scrolling { Failed(it) { model.load() } } }
    }
    val ideas = ideasBeside(apps.map { it.name })
    val state = if (query.isBlank()) BrowseState("", apps, ideas) else BrowseState(
        query,
        apps.about(query, { it.name }) { model.texts[it.id].orEmpty() },
        ideas.about(query, { it.name }) { "${it.name} ${it.tagline} ${it.words}" },
    )
    BrowseScreen(
        state,
        BrowseActions({ query = it }, onOpen, onMake, pick = { onIdea(it.id) }),
        top = { ProblemCard(problem, model::dismissProblem) },
    ) { id ->
        PlaygroundArt(id, apps.find { it.id == id }?.name.orEmpty(), words = null, named = false, model.pictures)
    }
}
