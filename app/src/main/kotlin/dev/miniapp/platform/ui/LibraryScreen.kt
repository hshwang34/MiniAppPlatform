package dev.miniapp.platform.ui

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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val gateway: Gateway,
    private val screens: LastScreens,
    internal val faces: TileFaces,
) : PlatformViewModel() {
    /** Changes with every new picture. */
    val pictures = screens.version
    /** Changes with everything that could make a picture old, also when the number of saved items stays the same. */
    val changes = gateway.version

    /** Null until the first load. */
    val apps = MutableStateFlow<List<BoardApp>?>(null)

    /** Where an upgrade turned changes by the assistant off, until the person decides. */
    val changesOff = MutableStateFlow<List<InstalledApp>>(emptyList())
    /** What to go back to, oldest first, since arranging started. */
    val steps = MutableStateFlow<List<Step>>(emptyList())
    private val oneAtATime = Mutex()

    init {
        gateway.version.onEach {
            attempt {
                changesOff.value = gateway.changesTurnedOff()
                val board = gateway.board()
                // The places in the steps were counted with an app that is gone.
                if (apps.value.orEmpty().any { old -> board.none { it.app.appId == old.app.appId } }) forgetSteps()
                apps.value = board
                screens.keepOnly(board.map { it.app.appId }.toSet())
                faces.keepOnly(board.map { it.app.appId }.toSet())
            }
         }.launchIn(viewModelScope)
    }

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
            steps.value += Step(appId, place, board[place].size)
        }
    }

    fun undo() = attempt {
        oneAtATime.withLock {
            val step = steps.value.lastOrNull() ?: return@withLock
            gateway.moveTile(step.appId, step.place)
            gateway.resizeTile(step.appId, step.size)
            steps.value = steps.value.dropLast(1)
        }
    }

    fun forgetSteps() {
        steps.value = emptyList()
    }

    /** One tile as it was before a change. */
    data class Step(val appId: String, val place: Int, val size: TileSize)
}

/** Home, with a tile for each app. A tile shows the app's last screen, because no app can draw its own tile yet. */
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
    // It has been seen once the person leaves.
    DisposableEffect(new) { onDispose { if (new != null) add.shown() } }

    HomeScreen(
        HomeState(
            tiles = board?.map { HomeTile(it.app.appId, it.app.name, saved(it.savedItems), wide = it.size == TileSize.WIDE, lineAbove = inWords[it.app.appId] == true) },
            arranging = arranging,
            selected = selected,
            canUndoStep = steps.isNotEmpty(),
            show = new,
            lead = board?.let(::lead).orEmpty(),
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
            change = { id ->
                apps.orEmpty().find { it.app.appId == id }?.let { onArranging(false); onChange(id, visibleText(it.app.name)) }
            },
        ),
        top = {
            // Part of the board, so it is there when the person comes back and never rises over the way home.
            NewAppCard(
                unknown.takeIf { !arranging }?.let { visibleText(it.name) },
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
    ) { id, _ ->
        val here = board.orEmpty().find { it.app.appId == id }
        (here ?: known[id])?.let { TileArt(it, model, keep = arranging || here == null) { words -> if (words) inWords[id] = true else inWords.remove(id) } }
    }
    Removing(removal) { selected = null }
    // Without a tile there is nothing to arrange.
    LaunchedEffect(board?.isEmpty()) { if (board?.isEmpty() == true) onArranging(false) }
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
 * @param name null when there is no new app to tell about.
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

private fun saved(items: Int) = when (items) {
    0 -> "Nothing saved yet"
    1 -> "1 saved item"
    else -> "$items saved items"
}

/** Only what is counted here. What the items mean is known to the apps alone. */
internal fun lead(board: List<BoardApp>): String {
    val items = board.sumOf { it.savedItems }
    val using = board.count { it.savedItems > 0 }
    return when {
        // One tile says it all, and so does every tile with nothing saved.
        board.size < 2 || items == 0 -> ""
        items == 1 -> "*1 saved item* in one app"
        using == 1 -> "*$items saved items* in one app"
        else -> "*$items saved items* in $using apps"
    }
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
