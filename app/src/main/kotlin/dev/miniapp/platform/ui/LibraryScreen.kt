package dev.miniapp.platform.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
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
import dev.miniapp.core.rows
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
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT

    PlatformScaffold(
        "Your apps",
        navigation,
        home = true,
        actions = { IconAction(R.drawable.ic_activity, "Activity") { navigation.open(ActivityRoute) } },
        bottom = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
                MainButton("Make an app", onClick = { studioMissing = !context.openStudio() })
                QuietButton(
                    if (installing) "Installing…" else "Install a mini-app",
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !installing,
                )
            }
        },
    ) { padding ->
        BoxWithConstraints {
            val space = maxWidth - Space.L.dp * 2
            // As many small tiles side by side as fit. Large text needs the whole width, whatever size was chosen.
            val across = if (largeText) 1 else ((space + GAP) / (SMALL_TILE + GAP)).toInt().coerceAtLeast(1)
            val small = (space - GAP * (across - 1)) / across
            LazyColumn(
                Modifier.fillMaxWidth(),
                state = list,
                contentPadding = padding,
                verticalArrangement = Arrangement.spacedBy(GAP),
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
                items(apps.orEmpty().rows(across * TileSize.SMALL.columns), key = { it.first().app.appId }) { row ->
                    // Every tile is as high as the highest one in its row.
                    Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(GAP)) {
                        for (item in row) key(item.app.appId) {
                            val tiles = (item.size.columns / TileSize.SMALL.columns).coerceAtMost(across)
                            AppTile(
                                item,
                                Modifier.width(small * tiles + GAP * (tiles - 1)).fillMaxHeight(),
                                onOpen = { navigation.open(AppRoute(item.app.appId)) },
                                onAccess = { navigation.open(AccessRoute(item.app.appId)) },
                            )
                        }
                    }
                }
                if (apps?.isNotEmpty() == true) item {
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
}

/** One message for all apps. It says what the person agrees to now, because that is not what they agreed to before. */
@Composable
private fun ChangesOffCard(names: List<String>, onAnswer: (Boolean) -> Unit) = Panel {
    Heading("The assistant can't make changes now", style = MaterialTheme.typography.titleMedium)
    Text(
        "It used to ask you before each change. Now it saves at once, deletions included, and you can undo it. " +
            "So changes are off in ${inOneLine(names)} until you allow them again.",
        Modifier.padding(vertical = Space.S.dp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
        SmallButton("Allow changes", { onAnswer(true) })
        SmallButton("Keep off", { onAnswer(false) })
    }
    Support("You can choose for each app under Access.", Modifier.padding(top = Space.S.dp))
}

private fun inOneLine(names: List<String>) =
    if (names.size == 1) names.single() else names.dropLast(1).joinToString() + " and " + names.last()

private val GAP = Space.M.dp

/** The narrowest a small tile gets while another fits beside it. */
private val SMALL_TILE = 150.dp

/** Only what is true and known. A picture has to come from the app itself, which can't supply one yet. */
@Composable
private fun AppTile(item: BoardApp, modifier: Modifier, onOpen: () -> Unit, onAccess: () -> Unit) = Surface(
    onClick = onOpen,
    modifier = modifier.semantics { role = Role.Button },
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Column(
        Modifier.heightIn(min = if (item.size == TileSize.WIDE) 168.dp else 120.dp)
            .padding(start = Space.L.dp, top = Space.L.dp),
        Arrangement.SpaceBetween,
    ) {
        Column(Modifier.padding(end = Space.L.dp)) {
            Text(item.app.name, style = MaterialTheme.typography.titleMedium)
            Support(
                when (item.savedItems) {
                    0 -> "Nothing saved yet"
                    1 -> "1 saved item"
                    else -> "${item.savedItems} saved items"
                },
            )
        }
        // Reachable without opening the app, so access can be turned off without running its code.
        Box(Modifier.align(Alignment.End)) { IconAction(R.drawable.ic_access, "Access for ${item.app.name}", onAccess) }
    }
}

/** From here on, a layout made for normal text has to change. */
internal const val LARGE_TEXT = 1.5f
