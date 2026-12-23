package dev.miniapp.platform.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.BoardApp
import dev.miniapp.core.Gateway
import dev.miniapp.core.TileSize
import dev.miniapp.design.IconAction
import dev.miniapp.design.MainButton
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.R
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

    init {
        gateway.version.onEach {
            attempt { apps.value = gateway.board() }
         }.launchIn(viewModelScope)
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
    val context = LocalContext.current
    var studioMissing by rememberSaveable { mutableStateOf(false) }
    // Package files have no registered type, so the picker shows every file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) model.install(file)
    }
    val grid = rememberLazyGridState()
    // A message is at the top, and nobody would see it from further down.
    LaunchedEffect(studioMissing, problem) { if (studioMissing || problem != null) grid.scrollToItem(0) }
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
        LazyVerticalGrid(
            BoardColumns,
            state = grid,
            contentPadding = padding,
            horizontalArrangement = Arrangement.spacedBy(Space.M.dp),
            verticalArrangement = Arrangement.spacedBy(Space.M.dp),
        ) {
            if (studioMissing) wide {
                ProblemCard("Making apps needs the companion app, which isn't on this phone yet.") { studioMissing = false }
            }
            if (problem != null) wide { ProblemCard(problem, model::dismissProblem) }
            if (apps?.isEmpty() == true) wide { Text("No mini-apps yet. Install one from a .miniapp file.") }
            items(
                apps.orEmpty(),
                key = { it.app.appId },
                // Large text needs the whole width, whatever size was chosen.
                span = { GridItemSpan(if (largeText) maxLineSpan else it.size.columns) },
            ) { item ->
                AppTile(
                    item,
                    onOpen = { navigation.open(AppRoute(item.app.appId)) },
                    onAccess = { navigation.open(AccessRoute(item.app.appId)) },
                )
            }
            if (apps?.isNotEmpty() == true) wide {
                Column(
                    Modifier.clickable(role = Role.Button) { navigation.open(CommandRoute) }
                        .heightIn(min = Size.TOUCH.dp).padding(vertical = Space.S.dp),
                ) {
                    Text("Command", style = MaterialTheme.typography.titleSmall)
                    Support("Try the assistant's tools by hand. For testing, until voice is ready.")
                }
            }
        }
    }
}

/** Four columns on a phone, and more on a wider screen, so that a small tile stays at least 150dp wide. */
private object BoardColumns : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val small = (availableSize + spacing) / (150.dp.roundToPx() + spacing)
        val columns = (small * TileSize.SMALL.columns).coerceAtLeast(TileSize.WIDE.columns)
        val width = availableSize - spacing * (columns - 1)
        return List(columns) { width / columns + if (it < width % columns) 1 else 0 }
    }
}

private fun LazyGridScope.wide(content: @Composable () -> Unit) =
    item(span = { GridItemSpan(maxLineSpan) }) { content() }

/** Only what is true and known. A picture has to come from the app itself, which can't supply one yet. */
@Composable
private fun AppTile(item: BoardApp, onOpen: () -> Unit, onAccess: () -> Unit) = Surface(
    onClick = onOpen,
    modifier = Modifier.semantics { role = Role.Button },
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
