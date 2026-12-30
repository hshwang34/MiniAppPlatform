package dev.miniapp.platform.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dev.miniapp.core.BoardApp
import dev.miniapp.core.TileSize
import dev.miniapp.core.visibleText
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Space
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.platform.ui.ActivityRoute
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.add.AddViewModel
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.ui.question.RemoveViewModel
import dev.miniapp.platform.ui.question.Removing
import dev.miniapp.platform.ui.studio.openAssistantSetUp
import dev.miniapp.screens.HomeActions
import dev.miniapp.screens.HomeScreen
import dev.miniapp.screens.HomeState
import dev.miniapp.screens.HomeTile
import dev.miniapp.screens.TileButton
import dev.miniapp.screens.TileStatus
import dev.miniapp.screens.WidgetPicture
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Home, with a tile for each app. A tile shows the app's widget, or without one the app's last screen.
 *
 * @param onChange opens the chat an app was made in. Arranging ends first, so Home is as it was on the way back.
 * @param onGoOn goes on with the app that is still being made.
 * @param tileMotion lets a tile grow into its app.
 */
@Composable
fun LibraryScreen(
    navigation: NavController,
    add: AddViewModel,
    arranging: Boolean,
    onArranging: (Boolean) -> Unit,
    onMake: () -> Unit,
    onLookAround: () -> Unit,
    onChange: (packageId: String, name: String) -> Unit,
    onGoOn: (key: String) -> Unit,
    model: LibraryViewModel = hiltViewModel(),
    removal: RemoveViewModel = hiltViewModel(),
    tileMotion: @Composable (appId: String) -> Modifier = { Modifier },
) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val board = apps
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
    // The app that a screen reader's action has just changed.
    var moved by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = remember { ShownTiles() }
    SideEffect { board?.let(shown::keep) }
    WatchWidgets(board.orEmpty(), model, shown)
    val new = board?.find { it.app.packageId == added }?.app?.appId
    // It has been seen once the person leaves.
    DisposableEffect(new) { onDispose { if (new != null) add.shown() } }

    HomeScreen(
        HomeState(
            tiles = board?.map {
                val id = it.app.appId
                it.asTile(model.widgetFaces[id], shown.inWords[id] == true, model.pressed[id])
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
            open = {
                moved = null
                navigation.open(AppRoute(it))
            },
            access = { navigation.open(AccessRoute(it)) },
            make = onMake,
            discover = onLookAround,
            history = { navigation.open(ActivityRoute) },
            arrange = {
                model.forgetSteps()
                moved = null
                selected = it
                onArranging(true)
            },
            select = { selected = it },
            // Outside arranging only a screen reader can do these, and it is told the new place.
            move = { id, by ->
                model.move(id, by)
                moved = id
            },
            resize = { id, wide ->
                model.resize(id, if (wide) TileSize.WIDE else TileSize.SMALL)
                moved = id
            },
            undoStep = { model.undo() },
            done = {
                moved = null
                onArranging(false)
            },
            remove = { removal.ask(it) },
            press = model::press,
            goOn = onGoOn,
            change = { id ->
                board.orEmpty().find { it.app.appId == id }?.let {
                    onArranging(false)
                    onChange(it.app.packageId, visibleText(it.app.name))
                }
            },
        ),
        top = {
            NewAppNews(add, arranging, onAccess = { navigation.open(AccessRoute(it)) })
            if (problem != null || changesOff.isNotEmpty()) {
                Column(Modifier.padding(bottom = Space.XL.dp), Arrangement.spacedBy(Space.M.dp)) {
                    ProblemCard(problem) {
                        model.dismissProblem()
                        removal.dismissProblem()
                    }
                    if (changesOff.isNotEmpty()) ChangesOffCard(changesOff.map { it.name }) { allow ->
                        model.answerAboutChanges(allow)
                        // As in Access, because each change is then told with a notice.
                        if (allow) ChangeNotices.missingPermission(context)?.let(askForNotices::launch)
                    }
                }
            }
        },
        tileMotion = tileMotion,
        pictureArea = shown::place,
    ) { id, _ -> OwnPicture(id, board.orEmpty(), model, shown, arranging) }
    Removing(removal) { selected = null }
    // Without a tile there is nothing to arrange.
    LaunchedEffect(board?.isEmpty()) { if (board?.isEmpty() == true) onArranging(false) }
}

/** What is known about the tiles only because they are on the screen. */
@Stable
private class ShownTiles {
    private val known = mutableMapOf<String, BoardApp>()

    /** The tiles that say in words what is saved, where others show a picture. */
    val inWords = mutableStateMapOf<String, Boolean>()

    /** How large each tile's picture is on this screen, and whether the tile is told that it is wide. */
    val areas = mutableStateMapOf<String, Pair<Boolean, IntSize>>()

    /** A tile that fades after its app was removed still has its picture. */
    fun keep(board: List<BoardApp>) = board.forEach { known[it.app.appId] = it }

    fun before(id: String): BoardApp? = known[id]

    fun place(id: String, wide: Boolean, size: IntSize) {
        if (size.width > 0 && size.height > 0) areas[id] = wide to size
    }
}

/** @param inWords the tile says what is saved where its picture would be. */
internal fun BoardApp.asTile(widget: WidgetFace?, inWords: Boolean, pressed: String?) = HomeTile(
    // What the app says about itself now is worth more than how much is saved in it.
    app.appId,
    app.name,
    widget?.label?.trim()?.ifEmpty { null } ?: saved(savedItems),
    wide = size == TileSize.WIDE,
    status = widget?.status ?: TileStatus.READY,
    lineAbove = widget == null && inWords,
    buttons = widget?.buttons.orEmpty().map {
        TileButton(it.name, it.label, it.left, it.top, it.width, it.height, it.round)
    },
    pressed = pressed,
)

/** Keeps the picture of each app's widget as the day, the colors, the text size and the tile's size need it. */
@Composable
private fun WatchWidgets(board: List<BoardApp>, model: LibraryViewModel, shown: ShownTiles) {
    val day = today()
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    board.forEach { tile ->
        val id = tile.app.appId
        key(id) {
            val look = shown.areas[id]?.let { (wide, size) ->
                WidgetLook(day, dark, textSize, wide, size.width, size.height)
            }
            WidgetWatch(tile.app, model, look)
            // An app never opens on its widget's picture as if that were its screen, and its tile never says in
            // large words what its widget shows.
            if (model.widgetFaces[id] != null) SideEffect {
                model.faces.show(id, tile.app.name, null)
                shown.inWords.remove(id)
            }
        }
    }
}

/** What an app shows on its tile: its widget, or without one its last screen. */
@Composable
private fun OwnPicture(
    id: String,
    board: List<BoardApp>,
    model: LibraryViewModel,
    shown: ShownTiles,
    arranging: Boolean,
) {
    val here = board.find { it.app.appId == id }
    val tile = here ?: shown.before(id) ?: return
    val widget = model.widgetFaces[id]
    when {
        // Its widget, also while the tile fades after its app was removed.
        widget != null -> widget.picture?.let { WidgetPicture(it) }
        // Until it is known which it is, nothing takes the place for a moment: never the last screen of an app that
        // has a widget.
        model.hasWidget(tile.app) == false -> TileArt(tile, model, keep = arranging || here == null) { words ->
            if (words) shown.inWords[id] = true else shown.inWords.remove(id)
        }
    }
}

/**
 * Tells about an app that is new, or whose access an update turned off. It is part of the board, so it is there when
 * the person comes back and never rises over the way home.
 */
@Composable
private fun NewAppNews(add: AddViewModel, arranging: Boolean, onAccess: (appId: String) -> Unit) {
    val context = LocalContext.current
    val unknown by add.new.collectAsStateWithLifecycle()
    val turnedOff by add.turnedOff.collectAsStateWithLifecycle()
    val more by add.more.collectAsStateWithLifecycle()
    NewAppCard(
        unknown.takeIf { !arranging }?.let { visibleText(it.name) + if (more > 0) " and $more more" else "" },
        updated = unknown?.appId in turnedOff,
        // It stays until access is given there, or until it is closed.
        onAccess = { unknown?.let { onAccess(it.appId) } },
        // Setting the assistant up gives it no access to this app, so the card is still true afterwards.
        onSetUp = { context.openAssistantSetUp() },
        onClose = add::introduced,
    )
}
