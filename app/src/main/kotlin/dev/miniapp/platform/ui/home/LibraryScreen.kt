package dev.miniapp.platform.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntSize
import dev.miniapp.core.visibleText
import dev.miniapp.design.Motion
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.platform.ui.ActivityRoute
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.TileFaces
import dev.miniapp.platform.ui.TilePicture
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.decode
import dev.miniapp.platform.ui.motionOff
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.ui.question.RemoveViewModel
import dev.miniapp.platform.ui.question.Removing
import dev.miniapp.platform.ui.studio.openAssistantSetUp
import dev.miniapp.screens.Tool
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.BoardApp
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.TileSize
import dev.miniapp.core.inOneLine
import dev.miniapp.design.Heading
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.install.DraftOnHome
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.HomeActions
import dev.miniapp.screens.HomeScreen
import dev.miniapp.screens.HomeState
import dev.miniapp.screens.HomeTile
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.SavedFace
import dev.miniapp.platform.data.NORMAL_TEXT
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import javax.inject.Inject
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import androidx.compose.runtime.key
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.miniapp.core.Pressed
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.WidgetButton
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.web.WidgetPainter
import dev.miniapp.screens.TileStatus
import dev.miniapp.screens.TileButton
import dev.miniapp.screens.WidgetPicture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val gateway: Gateway,
    private val screens: LastScreens,
    internal val faces: TileFaces,
    private val widgets: WidgetPictures,
    private val painter: WidgetPainter,
    draftOnHome: DraftOnHome,
) : PlatformViewModel() {
    /** The app that is still being made in Studio. */
    val draft = draftOnHome.app
    /** Changes with every new picture. */
    val pictures = screens.version
    /** Changes with everything that could make a picture old, also when the number of saved items stays the same. */
    val changes = gateway.version

    private val _apps = MutableStateFlow<List<BoardApp>?>(null)
    /** Null until the first load. */
    val apps: StateFlow<List<BoardApp>?> = _apps.asStateFlow()

    private val _changesOff = MutableStateFlow<List<InstalledApp>>(emptyList())
    /** Where an upgrade turned changes by the assistant off, until the person decides. */
    val changesOff: StateFlow<List<InstalledApp>> = _changesOff.asStateFlow()
    private val _steps = MutableStateFlow<List<Step>>(emptyList())
    /** What to go back to, oldest first, since arranging started. */
    val steps: StateFlow<List<Step>> = _steps.asStateFlow()
    private val oneAtATime = Mutex()

    /** Which apps have a widget, by app and version. Read once from the app's files. */
    private val withWidget = mutableStateMapOf<String, Boolean>()
    /** What each widget's tile shows now. The tiles read this, so a tile that comes back has its picture at once. */
    internal val widgetFaces = mutableStateMapOf<String, WidgetFace>()
    /** How each widget's tile looks on the screen now. Without it nothing can be drawn for it. */
    private val looks = HashMap<String, WidgetLook>()
    /** The last stamp seen for each app, to tell what the person just changed from what only got old. */
    private val stamps = HashMap<String, String>()
    private val oneWidgetAtATime = Mutex()

    init {
        // One after another and each to its end, because a load does more than read: one that stopped half-way could keep
        // steps that no longer fit, or forget which widget the person just changed. The last one is always the newest.
        viewModelScope.launch {
            gateway.version.collect { tellingProblems {
                _changesOff.value = gateway.changesTurnedOff()
                val board = gateway.board()
                // The places in the steps were counted with an app that is gone.
                if (apps.value.orEmpty().any { old -> board.none { it.app.appId == old.app.appId } }) forgetSteps()
                // Known before the tiles are shown, so none shows the app's last screen where its widget belongs.
                for (tile in board) isWidget(tile.app)
                _apps.value = board
                val here = board.map { it.app.appId }.toSet()
                screens.keepOnly(here)
                faces.keepOnly(here)
                widgets.keepOnly(here)
                painter.keepOnly(here)
                looks.keys.retainAll(here)
                // One app's save changes only that app's stamp, so only its widget is drawn again.
                for (tile in board) refresh(tile.app)
            } }
        }
        // A new picture, or a widget that was stopped or may be tried again.
        merge(widgets.version.drop(1), painter.stopped.drop(1)).onEach {
            attempt { for (tile in apps.value.orEmpty()) refresh(tile.app) }
        }.launchIn(viewModelScope)
    }

    /** Null until it is known. */
    internal fun hasWidget(app: InstalledApp): Boolean? = withWidget[app.appId + "/" + app.revision]

    private suspend fun isWidget(app: InstalledApp): Boolean = hasWidget(app)
        ?: withContext(Dispatchers.IO) { painter.hasWidget(app) }.also { withWidget[app.appId + "/" + app.revision] = it }

    /** Says how an app's tile looks now. If the app has a widget, its picture for exactly that is found or drawn. */
    internal fun look(app: InstalledApp, look: WidgetLook) {
        if (looks.put(app.appId, look) == look && app.appId in widgetFaces) return
        viewModelScope.launch {
            try {
                refresh(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The tile stays as it is, and is looked at again with the next change.
            }
        }
    }

    /**
     * What the tile of an app with a widget shows: its picture if one is kept for exactly the app's data and version,
     * the day, light or dark, the text size and the tile's size. Otherwise a new one is asked for, and until it comes
     * the old one may be shown dimmed, never as current.
     */
    private suspend fun refresh(app: InstalledApp) = oneWidgetAtATime.withLock {
        val look = looks[app.appId] ?: return@withLock
        if (!isWidget(app)) {
            widgetFaces.remove(app.appId)
            return@withLock
        }
        val stamp = try {
            gateway.tileStamp(app.appId)
        } catch (_: Refusal) {
            // Removed in between. Its tile is on its way out.
            return@withLock
        }
        val key = keyOf(app, look, stamp)
        val changed = stamps.put(app.appId, stamp).let { it != null && it != stamp }
        val before = widgetFaces[app.appId]
        val kept = widgets.find(key)
        // The same file is the same picture, so it is not read a second time.
        val picture = if (kept == null) null else before?.takeIf { it.file == kept.file }?.picture ?: decode { kept.open() }
        widgetFaces[app.appId] = when {
            kept != null && kept.current && picture != null -> WidgetFace(TileStatus.READY, picture, kept.label, kept.file, kept.facts.buttons)
            painter.isStopped(key) -> WidgetFace(TileStatus.STOPPED)
            else -> {
                painter.request(key, first = changed)
                if (picture != null) WidgetFace(TileStatus.UPDATING, picture, file = kept?.file) else WidgetFace(TileStatus.STARTING)
            }
        }
    }

    /** The button of each app's widget that was tapped and isn't saved yet. */
    internal val pressed = mutableStateMapOf<String, String>()

    /** The person tapped a button on an app's widget: the app's own code for it runs and what it changes is saved. */
    fun press(appId: String, name: String) {
        val look = looks[appId]
        if (look == null || appId in pressed) return
        pressed[appId] = name
        attempt {
            try {
                val key = keyOf(gateway.app(appId), look, gateway.tileStamp(appId))
                if (painter.press(key, name) != Pressed.SAVED) throw Refusal(RefusalCode.TOOL_FAILED, "That didn’t save. Open the app to try again.")
            } finally {
                pressed -= appId
            }
        }
    }

    private fun keyOf(app: InstalledApp, look: WidgetLook, stamp: String) =
        WidgetKey(app.appId, app.revision, stamp, look.day, look.dark, look.textSize, look.wide, look.width, look.height)

    /** What the app last showed, or null if something in it has changed since. An old picture never looks current. */
    internal suspend fun picture(app: InstalledApp, dark: Boolean, textSize: Int): TilePicture? {
        val kept = screens.find(app.appId, dark, lastChange(app, gateway.activity(app.appId)), textSize) ?: return null
        return decode { kept.file.inputStream() }?.let { TilePicture(it, kept.exact) }
    }

    fun answerAboutChanges(allow: Boolean) = changesOff.value.map { it.appId }.let { shown ->
        attempt { gateway.answerAboutChanges(shown, allow) }
    }

    /** Moves a tile [by] places from where it is once every earlier tap has been handled. */
    fun move(appId: String, by: Int) = change(appId) { place ->
        gateway.moveTile(appId, (place + by).coerceAtLeast(0))
    }

    fun resize(appId: String, size: TileSize) = change(appId) { gateway.resizeTile(appId, size) }

    private fun change(appId: String, block: suspend (place: Int) -> Unit) = attempt {
        oneAtATime.withLock {
            val board = gateway.board()
            val place = board.indexOfFirst { it.app.appId == appId }
            if (place < 0) return@withLock
            block(place)
            _steps.value += Step(appId, place, board[place].size)
        }
    }

    fun undo() = attempt {
        oneAtATime.withLock {
            val step = steps.value.lastOrNull() ?: return@withLock
            gateway.moveTile(step.appId, step.place)
            gateway.resizeTile(step.appId, step.size)
            _steps.value = steps.value.dropLast(1)
        }
    }

    fun forgetSteps() {
        _steps.value = emptyList()
    }

    /** One tile as it was before a change. */
    data class Step(val appId: String, val place: Int, val size: TileSize)
}

/** How a tile looks on the screen now: everything besides the app's own data that its widget's picture depends on. */
internal data class WidgetLook(val day: String, val dark: Boolean, val textSize: Int, val wide: Boolean, val width: Int, val height: Int)

/**
 * What the tile of an app with a widget shows.
 *
 * @property picture null while there is none to show. With [TileStatus.UPDATING] it is an old one.
 * @property label what the widget says its picture shows, for a screen reader.
 * @property buttons the buttons in the picture. None while it is an old one.
 */
internal class WidgetFace(val status: TileStatus, val picture: ImageBitmap? = null, val label: String? = null, val file: File? = null, val buttons: List<WidgetButton> = emptyList())

/** Home, with a tile for each app. A tile shows the app's widget, or without one the app's last screen. */
@Composable
fun LibraryScreen(
    navigation: NavController,
    add: AddViewModel,
    arranging: Boolean,
    onArranging: (Boolean) -> Unit,
    onMake: () -> Unit,
    onLookAround: () -> Unit,
    /** Opens the chat an app was made in. Arranging ends first, so Home is as it was on the way back. */
    onChange: (appId: String, name: String) -> Unit,
    /** Goes on with the app that is still being made. */
    onGoOn: (key: String) -> Unit,
    model: LibraryViewModel = hiltViewModel(),
    removal: RemoveViewModel = hiltViewModel(),
    /** Lets a tile grow into its app. */
    tileMotion: @Composable (appId: String) -> Modifier = { Modifier },
) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val notDone by model.problem.collectAsStateWithLifecycle()
    val notRemoved by removal.problem.collectAsStateWithLifecycle()
    val problem = notDone ?: notRemoved
    val changesOff by model.changesOff.collectAsStateWithLifecycle()
    val steps by model.steps.collectAsStateWithLifecycle()
    val draft by model.draft.collectAsStateWithLifecycle()
    val added by add.added.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askForNotices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    /** The app that a screen reader's action has just changed. */
    var moved by rememberSaveable { mutableStateOf<String?>(null) }
    val board = apps
    // A tile that fades after its app was removed still has its picture.
    val known = remember { mutableMapOf<String, BoardApp>() }
    board?.forEach { known[it.app.appId] = it }
    val new = board?.find { it.app.packageId == added }?.app?.appId
    // The tiles that say in words what is saved, where others show a picture.
    val inWords = remember { mutableStateMapOf<String, Boolean>() }
    val unknown by add.new.collectAsStateWithLifecycle()
    val turnedOff by add.turnedOff.collectAsStateWithLifecycle()
    val more by add.more.collectAsStateWithLifecycle()
    // How large each tile's picture is on this screen, and whether the tile is told that it is wide.
    val areas = remember { mutableStateMapOf<String, Pair<Boolean, IntSize>>() }
    val day = today()
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    board?.forEach { tile ->
        key(tile.app.appId) {
            val area = areas[tile.app.appId]
            WidgetWatch(tile.app, model, area?.let { (wide, size) -> WidgetLook(day, dark, textSize, wide, size.width, size.height) })
            // An app never opens on its widget's picture as if that were its screen, and its tile never says in
            // large words what its widget shows.
            if (model.widgetFaces[tile.app.appId] != null) SideEffect {
                model.faces.show(tile.app.appId, tile.app.name, null)
                inWords.remove(tile.app.appId)
            }
        }
    }
    // It has been seen once the person leaves.
    DisposableEffect(new) { onDispose { if (new != null) add.shown() } }

    HomeScreen(
        HomeState(
            tiles = board?.map {
                val widget = model.widgetFaces[it.app.appId]
                HomeTile(
                    // What the app says about itself now is worth more than how much is saved in it.
                    it.app.appId, it.app.name, widget?.label?.trim()?.ifEmpty { null } ?: saved(it.savedItems), wide = it.size == TileSize.WIDE,
                    status = widget?.status ?: TileStatus.READY,
                    lineAbove = widget == null && inWords[it.app.appId] == true,
                    buttons = widget?.buttons.orEmpty().map { b -> TileButton(b.name, b.label, b.left, b.top, b.width, b.height, b.round) },
                    pressed = model.pressed[it.app.appId],
                )
            },
            arranging = arranging,
            selected = selected,
            canUndoStep = steps.isNotEmpty(),
            show = new,
            draft = draft?.let { HomeTile(it.key, it.name, "Pick up where you left off", status = TileStatus.DRAFT) },
            moved = moved.takeIf { !arranging },
            told = listOf(problem, changesOff.size).takeIf { problem != null || changesOff.isNotEmpty() },
        ),
        HomeActions(
            open = { moved = null; navigation.open(AppRoute(it)) },
            access = { navigation.open(AccessRoute(it)) },
            make = onMake,
            discover = onLookAround,
            history = { navigation.open(ActivityRoute) },
            arrange = { model.forgetSteps(); moved = null; selected = it; onArranging(true) },
            select = { selected = it },
            // Outside arranging only a screen reader can do these, and it is told the new place.
            move = { id, by -> model.move(id, by); moved = id },
            resize = { id, wide -> model.resize(id, if (wide) TileSize.WIDE else TileSize.SMALL); moved = id },
            undoStep = { model.undo() },
            done = { moved = null; onArranging(false) },
            remove = { removal.ask(it) },
            press = model::press,
            goOn = onGoOn,
            change = { id ->
                apps.orEmpty().find { it.app.appId == id }?.let { onArranging(false); onChange(id, visibleText(it.app.name)) }
            },
        ),
        top = {
            // Part of the board, so it is there when the person comes back and never rises over the way home.
            NewAppCard(
                unknown.takeIf { !arranging }?.let { visibleText(it.name) + if (more > 0) " and $more more" else "" },
                updated = unknown?.appId in turnedOff,
                // It stays until access is given there, or until it is closed.
                onAccess = { unknown?.let { navigation.open(AccessRoute(it.appId)) } },
                // Setting the assistant up gives it no access to this app, so the card is still true afterwards.
                onSetUp = { context.openAssistantSetUp() },
                onClose = add::introduced,
            )
            if (problem != null || changesOff.isNotEmpty()) Column(Modifier.padding(bottom = Space.XL.dp), Arrangement.spacedBy(Space.M.dp)) {
                ProblemCard(problem) { model.dismissProblem(); removal.dismissProblem() }
                if (changesOff.isNotEmpty()) ChangesOffCard(changesOff.map { it.name }) { allow ->
                    model.answerAboutChanges(allow)
                    // As in Access, because each change is then told with a notice.
                    if (allow) ChangeNotices.missingPermission(context)?.let(askForNotices::launch)
                }
            }
        },
        tileMotion = tileMotion,
        pictureArea = { id, wide, size -> if (size.width > 0 && size.height > 0) areas[id] = wide to size },
    ) { id, _ ->
        val here = board.orEmpty().find { it.app.appId == id }
        val tile = here ?: known[id] ?: return@HomeScreen
        val widget = model.widgetFaces[id]
        when {
            // Its widget, also while the tile fades after its app was removed.
            widget != null -> widget.picture?.let { WidgetPicture(it) }
            // Until it is known which it is, nothing takes the place for a moment: never the last screen of an app
            // that has a widget.
            model.hasWidget(tile.app) == false ->
                TileArt(tile, model, keep = arranging || here == null) { words -> if (words) inWords[id] = true else inWords.remove(id) }
        }
    }
    Removing(removal) { selected = null }
    // Without a tile there is nothing to arrange.
    LaunchedEffect(board?.isEmpty()) { if (board?.isEmpty() == true) onArranging(false) }
}

/**
 * Tells the model how an app's tile looks now, so the widget's picture is found or drawn for exactly that. It shows
 * nothing itself: a tile that has no picture yet still has to ask for one.
 */
@Composable
private fun WidgetWatch(app: InstalledApp, model: LibraryViewModel, look: WidgetLook?) {
    var settled by remember { mutableStateOf<WidgetLook?>(null) }
    LaunchedEffect(app, look) {
        if (look == null) return@LaunchedEffect
        // A tile that glides or grows has a new size with every frame. Only the size it comes to rest at is drawn.
        if (settled != null && settled != look) delay(SETTLED_MILLIS)
        settled = look
        model.look(app, look)
    }
}

private const val SETTLED_MILLIS = 150L

/** The local day, which changes at midnight and is read again whenever the screen comes back. */
@Composable
internal fun today(): String {
    var day by remember { mutableStateOf(LocalDate.now().toString()) }
    LifecycleResumeEffect(Unit) {
        day = LocalDate.now().toString()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalDateTime.now()
            // A little past midnight, so the day has changed for sure.
            delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMillis() + 1_000)
            day = LocalDate.now().toString()
        }
    }
    return day
}

/** What a tile shows where an app would draw its own. */
internal enum class Face { NOTHING, PICTURE, WORDS }

/**
 * A picture of the app as long as one is true: the one that was just read, or while [keep] the one from before. Without
 * one, the tile says in words what is saved. Until it is known, nothing takes their place for a moment.
 */
internal fun face(known: Boolean, picture: Boolean, kept: Boolean, keep: Boolean): Face = when {
    picture || (kept && keep) -> Face.PICTURE
    known -> Face.WORDS
    else -> Face.NOTHING
}

/**
 * The app as the person left it. Before that, and once something else has changed it, how much is saved in it: the
 * name stands below already, and a picture that is no longer true is never shown.
 *
 * @param keep true while tiles are arranged or one fades away. Its picture then stays as it was, because moving or
 * removing a tile is no news about what is in the app, and a tile that turns blank under the finger looks broken.
 * @param inWords told whether the tile says what is saved in place of a picture.
 */
@Composable
private fun TileArt(tile: BoardApp, model: LibraryViewModel, keep: Boolean, inWords: (Boolean) -> Unit) {
    val version by model.pictures.collectAsStateWithLifecycle()
    val changes by model.changes.collectAsStateWithLifecycle()
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    // While a new one is read, the old one stays.
    var known by remember { mutableStateOf(false) }
    val key = listOf(tile.app, version, changes, dark, textSize)
    // What the picture in [now] was read for.
    var readFor by remember { mutableStateOf<Any?>(null) }
    val now by produceState<TilePicture?>(null, tile.app, version, changes, dark, textSize) {
        value = model.picture(tile.app, dark, textSize)
        readFor = key
        known = true
    }
    // Coming back from the app, the tile starts on what the app just showed, and coming back from another place on
    // what it showed before, if that is still what would be read. So it is never blank on the way.
    var last by remember { mutableStateOf(model.faces.justLeft(tile.app.appId) ?: model.faces.unchanged(tile.app.appId, key)) }
    LaunchedEffect(now) { now?.let { last = it } }
    val face = face(known, now != null, last != null, keep || !known)
    // Told as soon as it is known, so the app's screen opens on what this tile shows.
    if (known) SideEffect {
        model.faces.show(tile.app.appId, tile.app.name, now, readFor)
        inWords(face == Face.WORDS)
    }
    when (face) {
        Face.PICTURE -> (now ?: last)?.let { AppPicture(it.image) }
        Face.WORDS -> SavedFace(saved(tile.savedItems))
        Face.NOTHING -> Unit
    }
}

/**
 * Without this, nobody would know that the assistant can use the app, and that it may not yet.
 *
 * @param name of the app, and how many more there are. Null when there is no new app to tell about.
 * @param updated true for an app that is not new: an update turned the access off that the assistant had.
 */
@Composable
private fun NewAppCard(name: String?, updated: Boolean, onAccess: () -> Unit, onSetUp: () -> Unit, onClose: () -> Unit) {
    // What it shows while it leaves.
    var last by remember { mutableStateOf(name.orEmpty()) }
    var wasUpdated by remember { mutableStateOf(updated) }
    if (name != null) { last = name; wasUpdated = updated }
    val card = @Composable {
        Panel(Modifier.padding(bottom = Space.XL.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.M.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (wasUpdated) "The update turned off the assistant's access to $last." else "The assistant can't use $last until you allow it.",
                    Modifier.weight(1f),
                )
                Tool(dev.miniapp.screens.R.drawable.ic_close, "Close", onClose)
            }
            FlowRow(Modifier.padding(top = Space.S.dp), Arrangement.spacedBy(Space.S.dp), Arrangement.spacedBy(Space.S.dp)) {
                SmallButton("Choose access", onAccess)
                // Someone whose assistant had access has set it up already.
                if (!wasUpdated) SmallButton("Set up the assistant", onSetUp)
            }
        }
    }
    // With animations turned off it is there or gone in the same frame as the tiles below it, so they are never seen
    // in another place first.
    if (motionOff()) {
        if (name != null) card()
    } else AnimatedVisibility(
        name != null,
        enter = expandVertically(Motion.settle(IntSize.VisibilityThreshold)) + fadeIn(Motion.move()),
        // Its room is given up at once, and it fades where it stood. The tiles glide up by themselves, so they are
        // moved once, and not a second time by a card that shrinks slowly.
        exit = shrinkVertically(snap(), clip = false) + fadeOut(Motion.tap()),
    ) { card() }
}

/** When what an app shows may last have changed: by a save, by an undo or by a new version of it. */
internal fun lastChange(app: InstalledApp, history: List<ReceiptSummary>): Long =
    (history.flatMap { listOfNotNull(it.savedAt, it.undoneAt) } + app.installedAt).max()

internal fun saved(items: Int) = when (items) {
    0 -> "Nothing saved yet"
    1 -> "1 saved item"
    else -> "$items saved items"
}

/** One message for all apps. It says what the person agrees to now, because that is not what they agreed to before. */
@Composable
private fun ChangesOffCard(names: List<String>, onAnswer: (Boolean) -> Unit) = Panel {
    Heading("The assistant can't make changes now", style = MaterialTheme.typography.titleMedium)
    Text(
        "It now saves at once, deletions too, and you can undo it. " +
            "Changes stay off in ${names.inOneLine()} until you allow them.",
        Modifier.padding(vertical = Space.S.dp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
        SmallButton("Allow changes", { onAnswer(true) })
        SmallButton("Keep off", { onAnswer(false) })
    }
    Support("Or choose for each app in Access.", Modifier.padding(top = Space.S.dp))
}
