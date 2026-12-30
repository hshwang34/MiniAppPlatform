package dev.miniapp.platform.ui.you

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.core.content.edit
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.BoardApp
import dev.miniapp.core.Gateway
import dev.miniapp.core.Refusal
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Support
import dev.miniapp.platform.BuildConfig
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.CommandRoute
import dev.miniapp.platform.ui.LicensesRoute
import dev.miniapp.platform.ui.MomentumRoute
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.SettingsRoute
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.app.Failed
import dev.miniapp.platform.ui.decode
import dev.miniapp.platform.ui.back
import dev.miniapp.platform.ui.home.lastChange
import dev.miniapp.platform.ui.home.saved
import dev.miniapp.platform.ui.home.today
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.ui.studio.openAssistantSetUp
import dev.miniapp.platform.web.WidgetPainter
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.FACE_COUNT
import dev.miniapp.screens.Frame
import dev.miniapp.screens.LONGEST_NAME
import dev.miniapp.screens.MadeHere
import dev.miniapp.screens.MineApp
import dev.miniapp.screens.MomentumScreen
import dev.miniapp.screens.ProfileActions
import dev.miniapp.screens.ProfileScreen
import dev.miniapp.screens.ProfileState
import dev.miniapp.screens.SavedFace
import dev.miniapp.screens.Scrolling
import dev.miniapp.screens.SettingsActions
import dev.miniapp.screens.SettingsScreen
import dev.miniapp.screens.WidgetPicture
import dev.miniapp.screens.isShort
import dev.miniapp.core.visibleText
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Short enough to stand beside the app's name. */
internal fun AssistantAccess.inWords() = when {
    read && change -> "Reads and changes"
    read -> "Reads only"
    change -> "Changes only"
    else -> "Off"
}

/** The apps that the person made: all but those that come from the Playground. A remix has an ID of its own, so it counts. */
internal fun List<BoardApp>.madeHere(playground: Set<String>): List<BoardApp> = filter { it.app.packageId !in playground }

/** What the picture of an app on You is drawn for. */
internal data class ProfileLook(val day: String, val dark: Boolean, val textSize: Int, val size: IntSize)

/** What stands in the place of an app's picture on You. */
internal sealed interface ProfileFace {
    /** @property current false for an old one, which is dimmed while a new one is drawn. */
    class Widget(val image: ImageBitmap, val current: Boolean) : ProfileFace
    class Screen(val image: ImageBitmap) : ProfileFace
    data class Words(val line: String) : ProfileFace
}

@HiltViewModel
class YouViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    private val screens: LastScreens,
    private val widgets: WidgetPictures,
    private val painter: WidgetPainter,
) : PlatformViewModel() {
    private val kept = context.getSharedPreferences("you", Context.MODE_PRIVATE)
    private val _name = MutableStateFlow(kept.getString(NAME, null) ?: if (BuildConfig.DEBUG) EXAMPLE_NAME else "")
    val name: StateFlow<String> = _name.asStateFlow()
    private val _face = MutableStateFlow(kept.getInt(FACE, 0))
    val face: StateFlow<Int> = _face.asStateFlow()
    private val _following = MutableStateFlow(kept.getStringSet(FOLLOWING, null).orEmpty().toSet())
    val following: StateFlow<Set<String>> = _following.asStateFlow()
    private val _apps = MutableStateFlow<List<BoardApp>?>(null)
    /** Null until the first load. */
    val apps: StateFlow<List<BoardApp>?> = _apps.asStateFlow()
    internal val faces = mutableStateMapOf<String, ProfileFace>()
    private val looks = HashMap<String, ProfileLook>()
    private val oneAtATime = Mutex()

    init {
        attemptLatest(gateway.version) { read() }
        merge(widgets.version.drop(1), painter.stopped.drop(1), screens.version.drop(1)).onEach { attempt { refresh() } }.launchIn(viewModelScope)
    }

    fun load() = attempt { read() }

    private suspend fun read() {
        _apps.value = gateway.board().madeHere(readyApps.all().map { it.pkg.manifest.id }.toSet())
        refresh()
    }

    fun rename(to: String) {
        _name.value = visibleText(to).trim().take(LONGEST_NAME)
        kept.edit { putString(NAME, name.value) }
    }

    fun newFace() {
        // Seven steps on, so that the color, the eyes and the mouth all change in turn.
        _face.value = (face.value + 7) % FACE_COUNT
        kept.edit { putInt(FACE, face.value) }
    }

    fun follow(person: String) {
        _following.value = if (person in following.value) following.value - person else following.value + person
        kept.edit { putStringSet(FOLLOWING, following.value) }
    }

    /** Says how large an app's picture is on the screen now, and what else it depends on. */
    internal fun look(appId: String, look: ProfileLook) {
        if (looks.put(appId, look) != look) attempt { refresh(appId) }
    }

    private suspend fun refresh(only: String? = null) = oneAtATime.withLock {
        for (made in apps.value.orEmpty()) if (only == null || made.app.appId == only) try {
            looks[made.app.appId]?.let { look -> face(made, look)?.let { faces[made.app.appId] = it } }
        } catch (_: Refusal) {
            // Removed in between. It is gone from the list with the next load.
        }
    }

    /**
     * An app looks as it does on Home: its widget, or its last screen while that is still true, or in words what is
     * saved. The widget is drawn for this place, because the app's tile on Home can be a wide one. Null if there is
     * nothing to show yet.
     */
    private suspend fun face(made: BoardApp, look: ProfileLook): ProfileFace? {
        val app = made.app
        val words = ProfileFace.Words(saved(made.savedItems))
        if (!withContext(Dispatchers.IO) { painter.hasWidget(app) }) {
            val last = screens.find(app.appId, look.dark, lastChange(app, gateway.activity(app.appId)), look.textSize)
            return last?.let { decode { it.file.inputStream() } }?.let { ProfileFace.Screen(it) } ?: words
        }
        val key = WidgetKey(
            app.appId, app.revision, gateway.tileStamp(app.appId), look.day, look.dark, look.textSize,
            wide = false, look.size.width, look.size.height, where = "you-",
        )
        val found = widgets.find(key)
        val picture = found?.let { decode { it.open() } }
        if (found?.current == true && picture != null) return ProfileFace.Widget(picture, current = true)
        if (painter.isStopped(key)) return words
        painter.request(key)
        return picture?.let { ProfileFace.Widget(it, current = false) }
    }

    private companion object {
        const val NAME = "name"
        const val FACE = "face"
        const val FOLLOWING = "following"
    }
}

@Composable
fun YouPlace(navigation: NavController, onMake: () -> Unit, onPanel: (Boolean) -> Unit = {}, model: YouViewModel = hiltViewModel()) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val name by model.name.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val made = apps ?: return Frame(if (isShort()) "" else "You", bar = true) { problem?.let { Scrolling { Failed(it) { model.dismissProblem(); model.load() } } } }
    val sizes = remember { mutableStateMapOf<String, IntSize>() }
    val day = today()
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    for (one in made) key(one.app.appId) {
        val look = sizes[one.app.appId]?.let { ProfileLook(day, dark, textSize, it) }
        LaunchedEffect(look) { if (look != null) model.look(one.app.appId, look) }
    }
    val face by model.face.collectAsStateWithLifecycle()
    val following by model.following.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val own = profile(name, made, face, following)
    ProfileScreen(
        own.asShown(),
        ProfileActions(
            settings = { navigation.open(SettingsRoute) }, rename = model::rename, open = { navigation.open(AppRoute(it)) }, make = onMake,
            newFace = model::newFace, share = { context.sharePage(pageInWords(own)) }, follow = model::follow,
            momentum = { navigation.open(MomentumRoute(it)) }, panel = onPanel,
        ),
        top = { ProblemCard(problem, model::dismissProblem) },
        pictureArea = { id, size -> if (size.width > 0 && size.height > 0) sizes[id] = size },
    ) { id ->
        ProfileArt(model.faces[id])
    }
}

@Composable
private fun ProfileArt(face: ProfileFace?) {
    when (face) {
            // An old picture never looks current.
            is ProfileFace.Widget -> Box(Modifier.fillMaxSize().alpha(if (face.current) 1f else 0.3f)) { WidgetPicture(face.image) }
            is ProfileFace.Screen -> AppPicture(face.image)
            is ProfileFace.Words -> SavedFace(face.line)
            null -> Unit
        }
}

private fun profile(name: String, made: List<BoardApp>, face: Int, following: Set<String>) =
    ProfileState(name, made.map { MadeHere(it.app.appId, visibleText(it.app.name)) }, face, following = following)

/** Nobody can share an app yet, so a build that people get never shows the examples. */
private fun ProfileState.asShown() = if (BuildConfig.DEBUG) withExamples() else this

/** @param model the one of You, so the picture is the one that was just tapped. */
@Composable
fun MomentumPlace(appId: String, navigation: NavController, model: YouViewModel) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val state = profile("", apps ?: return, 0, emptySet()).asShown()
    val app = state.apps.find { it.id == appId } ?: return
    MomentumScreen(app, state.social?.news.orEmpty().filter { it.app == appId }, state.social?.reviews.orEmpty().filter { it.app == appId }, navigation::back, { navigation.open(AppRoute(appId)) }) { ProfileArt(model.faces[appId]) }
}

/** What is shared of the page: only what is true, so never an example. */
internal fun pageInWords(state: ProfileState): String =
    (if (state.name.isEmpty()) "I make" else "${state.name} makes") + " small apps with MiniApps: " + state.apps.joinToString(", ") { it.name }

/** The person picks who gets it, or nobody. */
private fun Context.sharePage(words: String) =
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words), null))

@HiltViewModel
class SettingsViewModel @Inject constructor(private val gateway: Gateway) : PlatformViewModel() {
    private val _apps = MutableStateFlow<List<MineApp>?>(null)
    /** Null until the first load. */
    val apps: StateFlow<List<MineApp>?> = _apps.asStateFlow()

    init {
        attemptLatest(gateway.version) { read() }
    }

    fun load() = attempt { read() }

    private suspend fun read() {
        _apps.value = gateway.apps().map { MineApp(it.appId, it.name, gateway.assistantAccess(it.appId).inWords()) }
    }
}

@Composable
fun SettingsPlace(navigation: NavController, add: AddViewModel, model: SettingsViewModel = hiltViewModel()) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val notAdded by add.problem.collectAsStateWithLifecycle()
    // Package files have no registered type, so the picker shows every file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) add.fromFile(file)
    }
    val checking by add.checking.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val now = apps ?: return Frame("Settings", navigation::back) { problem?.let { Scrolling { Failed(it) { model.dismissProblem(); model.load() } } } }
    SettingsScreen(
        now,
        SettingsActions(
            back = navigation::back, access = { navigation.open(AccessRoute(it)) },
            setUp = { context.openAssistantSetUp() },
            licenses = { navigation.open(LicensesRoute) },
            // A person has no use for either.
            install = if (BuildConfig.DEBUG) ({ picker.launch(arrayOf("*/*")) }) else null,
            command = if (BuildConfig.DEBUG) ({ navigation.open(CommandRoute) }) else null,
        ),
    ) {
        ProblemCard(problem, model::dismissProblem)
        ProblemCard(notAdded, add::dismissProblem)
        if (checking) Support("Checking", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}
