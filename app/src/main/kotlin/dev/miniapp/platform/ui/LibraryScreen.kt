package dev.miniapp.platform.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.BoardApp
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.TileSize
import dev.miniapp.core.inOneLine
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.MainButton
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Size
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.R
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.install.Installer
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    private val installer: Installer,
) : PlatformViewModel() {
    /** Null until the first load. */
    val apps = MutableStateFlow<List<BoardApp>?>(null)
    val installing = MutableStateFlow(false)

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

    fun install(file: Uri) {
        if (installing.value) return
        installing.value = true
        dismissProblem()
        attempt {
            try {
                val pkg = installer.read {
                    context.contentResolver.openInputStream(file) ?: throw IOException("No file")
                }
                installer.install(pkg)
            } finally {
                installing.value = false
            }
        }
    }
}

@Composable
fun LibraryScreen(navigation: NavController, model: LibraryViewModel = hiltViewModel()) {
    val apps by model.apps.collectAsStateWithLifecycle()
    val installing by model.installing.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val changesOff by model.changesOff.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var studioMissing by rememberSaveable { mutableStateOf(false) }
    // Package files have no registered type, so the picker shows every file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) model.install(file)
    }
    val askForNotices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val list = rememberLazyListState()
    // A message is at the top, and nobody would see it from further down.
    LaunchedEffect(studioMissing, problem, changesOff.isNotEmpty()) {
        if (studioMissing || problem != null || changesOff.isNotEmpty()) list.scrollToItem(0)
    }
    val density = LocalDensity.current
    val board = apps.orEmpty()
    var across by remember { mutableIntStateOf(2) }
    // With one tile in a row, both sizes look the same.
    val canResize = across > 1
    var arranging by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    /** The app that a screen reader's action has just changed. */
    var moved by rememberSaveable { mutableStateOf<String?>(null) }
    val steps by model.steps.collectAsStateWithLifecycle()
    fun arrange(appId: String?) {
        model.forgetSteps()
        moved = null
        selected = appId
        arranging = true
    }
    fun changes(appId: String, then: () -> Unit = {}) = TileChanges(
        earlier = { model.move(appId, -1); then() },
        later = { model.move(appId, 1); then() },
        resize = { model.resize(appId, it); then() },
    )
    BackHandler(arranging) { arranging = false }

    PlatformScaffold(
        if (arranging) "Arrange" else "Your apps",
        navigation,
        home = true,
        actions = {
            if (!arranging) {
                // Holding a tile does the same, but nobody can see that.
                if (board.size > 1) IconAction(R.drawable.ic_arrange, "Arrange") { arrange(null) }
                IconAction(R.drawable.ic_activity, "Activity") { navigation.open(ActivityRoute) }
            }
        },
        bottom = {
            if (arranging) {
                val place = board.indexOfFirst { it.app.appId == selected }
                ArrangeBar(
                    board.getOrNull(place), place, board.size, canResize,
                    changes = selected?.let { changes(it) },
                    onUndo = if (steps.isEmpty()) null else ({ model.undo() }),
                    onDone = { arranging = false },
                )
            } else Column(verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
                val place = board.indexOfFirst { it.app.appId == moved }
                if (place >= 0) Text(
                    board[place].whereabouts(place, board.size, canResize),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleSmall,
                )
                MainButton("Make an app", onClick = { studioMissing = !context.openStudio() })
                QuietButton(
                    if (installing) "Installing…" else "Install a mini-app",
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !installing,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxWidth(),
            state = list,
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(Space.M.dp),
        ) {
            if (studioMissing) item {
                ProblemCard("Making apps needs the companion app, which isn't on this phone yet.") { studioMissing = false }
            }
            if (problem != null) item { ProblemCard(problem, model::dismissProblem) }
            if (changesOff.isNotEmpty()) item {
                ChangesOffCard(changesOff.map { it.name }) { allow ->
                    model.answerAboutChanges(allow)
                    // As in Access, because each change is then told with a notice.
                    if (allow) ChangeNotices.missingPermission(context)?.let(askForNotices::launch)
                }
            }
            if (apps?.isEmpty() == true) item { Text("No mini-apps yet. Install one from a .miniapp file.") }
            if (board.isNotEmpty()) item(key = "board") {
                BoardTiles(board, Modifier.fillMaxWidth().onSizeChanged { across = density.tilesAcross(it.width) }) { item ->
                    val appId = item.app.appId
                    AppTile(
                        item,
                        place = board.indexOf(item),
                        count = board.size,
                        canResize = canResize,
                        selected = if (arranging) appId == selected else null,
                        onTap = {
                            if (arranging) selected = appId else {
                                moved = null
                                navigation.open(AppRoute(appId))
                            }
                        },
                        onHold = { arrange(appId) },
                        onAccess = { navigation.open(AccessRoute(appId)) },
                        // Outside arranging only a screen reader can do this, and it is told the new place.
                        changes = changes(appId) { if (!arranging) moved = appId },
                    )
                }
            }
            if (board.isNotEmpty() && !arranging) item {
                Column(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { navigation.open(CommandRoute) }
                        .heightIn(min = Size.TOUCH.dp).padding(vertical = Space.S.dp),
                ) {
                    Text("Command", style = MaterialTheme.typography.titleSmall)
                    Support("Try the assistant's tools by hand. For testing, until voice is ready.")
                }
            }
        }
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

/** From here on, a layout made for normal text has to change. */
internal const val LARGE_TEXT = 1.5f
