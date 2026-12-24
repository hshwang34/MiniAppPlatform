package dev.miniapp.platform.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.visibleText
import dev.miniapp.design.Space
import dev.miniapp.platform.playground.IDEAS
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.playground.Trials
import dev.miniapp.platform.playground.about
import dev.miniapp.screens.BrowseActions
import dev.miniapp.screens.BrowseScreen
import dev.miniapp.screens.BrowseState
import dev.miniapp.screens.Cover
import dev.miniapp.screens.DesignArt
import dev.miniapp.screens.ReadyApp
import dev.miniapp.screens.TryScreen
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

@HiltViewModel
class PlaygroundViewModel @Inject constructor(private val gateway: Gateway, private val readyApps: ReadyApps) : PlatformViewModel() {
    /** Null until they have been read and checked. */
    val ready = MutableStateFlow<List<ReadyApp>?>(null)

    init {
        gateway.version.onEach {
            attempt {
                val here = gateway.apps().associate { it.packageId to it.versionCode }
                ready.value = readyApps.all().map {
                    val app = it.pkg.manifest
                    ReadyApp(app.id, visibleText(app.name), it.words?.let(::visibleText), app.id in here, here[app.id]?.let { mine -> mine < app.versionCode } == true)
                }
            }
        }.launchIn(viewModelScope)
    }
}

/** An idea's drawing, or the sentence of an app that is ready. */
@Composable
internal fun PlaygroundArt(id: String, ready: List<ReadyApp>) {
    val idea = IDEAS.find { it.idea.id == id }
    if (idea != null) DesignArt(idea.design) else ready.find { it.id == id }?.let { Cover(it.name, it.words, named = false) }
}

@Composable
fun PlaygroundScreen(onOpen: (String) -> Unit, onMake: (String) -> Unit, model: PlaygroundViewModel = hiltViewModel()) {
    val ready by model.ready.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val apps = ready ?: return
    val ideas = IDEAS.map { it.idea }
    val state = if (query.isBlank()) BrowseState("", apps, ideas) else BrowseState(
        query, apps.about(query) { "${it.name} ${it.words.orEmpty()}" }, ideas.about(query) { "${it.name} ${it.words}" },
    )
    BrowseScreen(state, BrowseActions({ query = it }, onOpen, onMake)) { PlaygroundArt(it, apps) }
}

/** An app that isn't installed, or a fresh copy of one that is. */
@HiltViewModel
class TryViewModel @Inject constructor(
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    private val trials: Trials,
) : PageViewModel() {
    val name = MutableStateFlow("")
    /** True if this version is newer than the one on the homepage. */
    val isNewer = MutableStateFlow(false)
    /** The same app on the homepage, if it is there. */
    val installed = MutableStateFlow<InstalledApp?>(null)

    override suspend fun prepare(id: String): Prepared {
        val ready = readyApps.find(id) ?: throw Refusal(RefusalCode.APP_NOT_FOUND, "This app isn't here any more.")
        name.value = visibleText(ready.pkg.manifest.name)
        installed.value = gateway.apps().find { it.packageId == id }
        isNewer.value = installed.value?.let { it.versionCode < ready.pkg.manifest.versionCode } == true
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
    TryScreen(
        name, onHome = installed != null, isNewer, onBack = navigation::back, onAdd = { add.fromPlayground(packageId) },
        onOpen = { installed?.let { navigation.open(AppRoute(it.appId)) } }, ready = name.isNotEmpty(), problem, add::dismissProblem,
    ) { Page(model, packageId) }
}
