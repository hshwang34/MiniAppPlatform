package dev.miniapp.platform.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import dev.miniapp.core.TileSize
import dev.miniapp.core.inOneLine
import dev.miniapp.design.Heading
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.screens.HomeActions
import dev.miniapp.screens.HomeScreen
import dev.miniapp.screens.HomeState
import dev.miniapp.screens.HomeTile
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.Tally
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val gateway: Gateway,
) : PlatformViewModel() {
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
                apps.value = gateway.board()
            }
         }.launchIn(viewModelScope)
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

/** Home, with a tile for each app. A tile shows only what the platform knows, because no app can draw its own yet. */
@Composable
fun LibraryScreen(
    navigation: NavController,
    add: AddViewModel,
    arranging: Boolean,
    onArranging: (Boolean) -> Unit,
    onMake: () -> Unit,
    onLookAround: () -> Unit,
    model: LibraryViewModel = hiltViewModel(),
) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val changesOff by model.changesOff.collectAsStateWithLifecycle()
    val steps by model.steps.collectAsStateWithLifecycle()
    val added by add.added.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askForNotices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    /** The app that a screen reader's action has just changed. */
    var moved by rememberSaveable { mutableStateOf<String?>(null) }
    val board = apps
    val new = board?.find { it.app.packageId == added }?.app?.appId
    // It has been seen once the person leaves.
    DisposableEffect(new) { onDispose { if (new != null) add.shown() } }

    HomeScreen(
        HomeState(
            tiles = board?.map { HomeTile(it.app.appId, it.app.name, saved(it.savedItems), wide = it.size == TileSize.WIDE) },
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
        ),
        top = {
            if (problem != null || changesOff.isNotEmpty()) Column(Modifier.padding(bottom = Space.XL.dp), Arrangement.spacedBy(Space.M.dp)) {
                ProblemCard(problem, model::dismissProblem)
                if (changesOff.isNotEmpty()) ChangesOffCard(changesOff.map { it.name }) { allow ->
                    model.answerAboutChanges(allow)
                    // As in Access, because each change is then told with a notice.
                    if (allow) ChangeNotices.missingPermission(context)?.let(askForNotices::launch)
                }
            }
        },
    ) { id, _ -> Tally(board.orEmpty().find { it.app.appId == id }?.savedItems ?: 0) }
}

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
        board.isEmpty() -> ""
        items == 0 -> "Open an app and *save your first thing*"
        items == 1 -> "*1 item* saved so far"
        using == 1 -> "*$items items* saved in one app"
        else -> "*$items items* saved in $using apps"
    }
}

/** One message for all apps. It says what the person agrees to now, because that is not what they agreed to before. */
@Composable
private fun ChangesOffCard(names: List<String>, onAnswer: (Boolean) -> Unit) = Panel {
    Heading("The assistant can't make changes now", style = MaterialTheme.typography.titleMedium)
    Text(
        "It used to ask you before each change. Now it saves at once, deletions included, and you can undo it. " +
            "So changes are off in ${names.inOneLine()} until you allow them again.",
        Modifier.padding(vertical = Space.S.dp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
        SmallButton("Allow changes", { onAnswer(true) })
        SmallButton("Keep off", { onAnswer(false) })
    }
    Support("You can choose for each app under Access.", Modifier.padding(top = Space.S.dp))
}
