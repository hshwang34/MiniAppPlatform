package dev.miniapp.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Size
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import kotlinx.coroutines.flow.first

/** What a tile's widget is doing. The platform says this in words, never the widget. */
enum class TileStatus { READY, STARTING, CHANGED, UPDATING, STOPPED, DRAFT }

/** @param line what is true about the app now, such as "355 saved items". */
data class HomeTile(
    val id: String,
    val name: String,
    val line: String,
    val wide: Boolean = false,
    val status: TileStatus = TileStatus.READY,
)

/**
 * @param tiles null until they are known.
 * @param show a tile to scroll to, such as an app that was just made.
 * @param arranging while true, a tap selects a tile and nothing opens.
 */
data class HomeState(
    val tiles: List<HomeTile>?,
    val arranging: Boolean = false,
    val selected: String? = null,
    val canUndoStep: Boolean = false,
    val show: String? = null,
    /** True while an empty place asks for an app of the person's own. */
    val invite: Boolean = false,
)

class HomeActions(
    val open: (String) -> Unit,
    val access: (String) -> Unit,
    val make: () -> Unit,
    val discover: () -> Unit,
    val history: () -> Unit,
    /** Starts arranging, with one tile selected or none. */
    val arrange: (String?) -> Unit,
    val select: (String) -> Unit,
    /** Moves a tile this many places. */
    val move: (String, Int) -> Unit,
    val resize: (String, Boolean) -> Unit,
    val undoStep: () -> Unit,
    val done: () -> Unit,
)

/** @param widget draws an app's own picture of its current state, for a wide tile or a small one. */
@Composable
fun HomeScreen(
    state: HomeState,
    actions: HomeActions,
    /** Lets a tile grow into its app when it opens. */
    tileMotion: @Composable (id: String) -> Modifier = { Modifier },
    widget: @Composable (id: String, wide: Boolean) -> Unit,
) {
    val tiles = state.tiles
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT
    BackHandler(state.arranging, actions.done)
    Frame(
        if (state.arranging) "Arrange" else "Your apps",
        actions = {
            if (!state.arranging) {
                if ((tiles?.size ?: 0) > 1) IconAction(R.drawable.ic_arrange, "Arrange") { actions.arrange(null) }
                IconAction(R.drawable.ic_activity, "Recent changes", actions.history)
            }
        },
        bottom = if (state.arranging) ({ ArrangeBar(state, actions, canResize = !largeText) }) else null,
        bar = !state.arranging,
    ) {
        val scroll = rememberScrollState()
        // A new app is last. It is in view before its drawing arrives from the screen where it was made.
        val new = state.show != null && tiles?.lastOrNull()?.id == state.show
        LaunchedEffect(state.show, new) { if (new) { snapshotFlow { scroll.maxValue }.first { it in 1..<Int.MAX_VALUE }; scroll.scrollTo(scroll.maxValue) } }
        Scrolling(state = scroll) {
            if (tiles?.isEmpty() == true) EmptyBoard(actions)
            val invite = state.invite && !state.arranging && !tiles.isNullOrEmpty()
            if (tiles != null) Board(if (invite) tiles + INVITE else tiles, oneColumn = largeText) { tile, modifier ->
                if (tile === INVITE) return@Board Invite(modifier, actions.make)
                val place = tiles.indexOf(tile)
                Tile(
                    tile, modifier.then(tileMotion(tile.id)), largeText,
                    show = tile.id == state.show && !new,
                    selected = if (state.arranging) tile.id == state.selected else null,
                    actions = actions,
                    changes = buildList {
                        if (place > 0) add("Move earlier" to { actions.move(tile.id, -1) })
                        if (place < tiles.lastIndex) add("Move later" to { actions.move(tile.id, 1) })
                        if (!largeText) add((if (tile.wide) "Make small" else "Make wide") to { actions.resize(tile.id, !tile.wide) })
                    },
                    widget = { widget(tile.id, tile.wide || largeText) },
                )
            }
        }
    }
}

private val INVITE = HomeTile("invite", "", "")

/** A place that is still open, so it is blue. */
@Composable
private fun Invite(modifier: Modifier, onMake: () -> Unit) = Column(
    modifier.draftFrame().tappable(onClick = onMake).heightIn(min = 150.dp).padding(Space.L.dp), Arrangement.SpaceBetween,
) {
    val colors = LocalPlatformColors.current
    Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(28.dp), tint = colors.draftText)
    Text("Describe your own", Modifier.padding(top = Space.L.dp), style = MaterialTheme.typography.titleMedium, color = colors.draftText)
}

@Composable
private fun EmptyBoard(actions: HomeActions) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.XL.dp),
        Arrangement.spacedBy(Space.XS.dp),
    ) {
        Heading("Nothing here yet")
        Text("Find an app someone made, or describe your own. It takes its place here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        MainButton("Look around", actions.discover, Modifier.padding(top = Space.L.dp))
        QuietButton("Make an app", actions.make, Modifier.padding(top = Space.XS.dp))
    }
}

/** Two small tiles in a row, or one wide one. Each is as high as the highest in its row. Tiles glide to a new place. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Board(tiles: List<HomeTile>, oneColumn: Boolean, tile: @Composable (HomeTile, Modifier) -> Unit) =
    LookaheadScope {
        Layout({ for (item in tiles) key(item.id) { tile(item, Modifier.animateBounds(this@LookaheadScope)) } }, Modifier.fillMaxWidth()) { parts, space ->
            val gap = Space.M.dp.roundToPx()
            val full = space.maxWidth
            val placed = mutableListOf<Triple<Placeable, Int, Int>>()
            var y = 0
            var next = 0
            while (next < tiles.size) {
                val alone = oneColumn || tiles[next].wide
                val pair = !alone && next + 1 < tiles.size && !tiles[next + 1].wide
                val width = if (alone) full else (full - gap) / 2
                val row = parts.subList(next, next + if (pair) 2 else 1)
                val height = row.maxOf { it.minIntrinsicHeight(width) }
                row.forEachIndexed { i, part ->
                    placed += Triple(part.measure(Constraints.fixed(width, height)), i * (width + gap), y)
                }
                y += height + gap
                next += row.size
            }
            layout(full, (y - gap).coerceAtLeast(0)) { for ((part, x, top) in placed) part.placeRelative(x, top) }
        }
    }

@Composable
private fun Tile(
    tile: HomeTile,
    modifier: Modifier,
    largeText: Boolean,
    show: Boolean,
    selected: Boolean?,
    actions: HomeActions,
    changes: List<Pair<String, () -> Unit>>,
    widget: @Composable () -> Unit,
) {
    val colors = LocalPlatformColors.current
    val draft = tile.status == TileStatus.DRAFT
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(show, selected, tile.wide) { if (show || selected == true) view.bringIntoView() }
    val shape = MaterialTheme.shapes.large
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    // It follows the finger, and turns back at once if the finger leaves.
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(MotionMillis.TAP), label = "press")
    val press = Modifier.combinedClickable(
        interactionSource = touch,
        indication = null,
        role = Role.Button,
        onClickLabel = if (selected == null) "Open" else "Select",
        onLongClickLabel = if (selected == null) "Arrange" else null,
        onLongClick = if (selected == null) ({ actions.arrange(tile.id) }) else null,
        onClick = { if (selected == null) actions.open(tile.id) else actions.select(tile.id) },
    ).semantics {
        customActions = changes.map { (label, change) -> CustomAccessibilityAction(label) { change(); true } }
        if (selected != null) this.selected = selected
    }
    val edge = when {
        selected == true -> BorderStroke(3.dp, colors.ink)
        draft -> null
        tile.status == TileStatus.CHANGED -> BorderStroke(2.5.dp, colors.ink)
        else -> BorderStroke(1.dp, colors.line)
    }
    Surface(
        modifier.bringIntoViewRequester(view).graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (draft) Modifier.draftFrame() else Modifier.clip(shape)).then(press),
        shape = if (draft) RectangleShape else shape,
        color = if (draft) Color.Transparent else colors.sheet,
        border = edge,
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().height(if (largeText) 186.dp else if (tile.wide) 164.dp else 122.dp)
                    .background(if (draft) Color.Transparent else colors.sheetInset),
            ) {
                when (tile.status) {
                    TileStatus.STARTING -> Unit
                    TileStatus.STOPPED -> Text(
                        "Tap to open and see the latest.",
                        Modifier.align(Alignment.CenterStart).padding(Space.M.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    // An old picture never looks current.
                    TileStatus.UPDATING -> Box(Modifier.fillMaxSize().alpha(0.3f)) { widget() }
                    else -> widget()
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = Space.L.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = Space.M.dp)) {
                    Text(tile.name, style = MaterialTheme.typography.titleMedium, color = if (draft) colors.draftText else colors.ink)
                    Text(
                        when (tile.status) {
                            TileStatus.STARTING -> "Starting…"
                            TileStatus.UPDATING -> "Updating…"
                            TileStatus.CHANGED -> "Just changed"
                            else -> tile.line
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (draft) colors.draftText else colors.inkSoft,
                    )
                }
                // The space stays while arranging, so no tile changes its height.
                if (selected != null || draft) Spacer(Modifier.size(Size.TOUCH.dp))
                else IconAction(R.drawable.ic_access, "Access for ${tile.name}") { actions.access(tile.id) }
            }
        }
    }
}

@Composable
private fun ArrangeBar(state: HomeState, actions: HomeActions, canResize: Boolean) {
    val tiles = state.tiles.orEmpty()
    val place = tiles.indexOfFirst { it.id == state.selected }
    val tile = tiles.getOrNull(place)
    Text(
        if (tile == null) "Tap a tile to move or resize it." else "${tile.name}, ${place + 1} of ${tiles.size}",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleSmall,
    )
    FlowRow(Modifier.padding(vertical = Space.S.dp), Arrangement.spacedBy(Space.S.dp)) {
        if (tile != null) {
            SmallButton("Earlier", { actions.move(tile.id, -1) }, enabled = place > 0)
            SmallButton("Later", { actions.move(tile.id, 1) }, enabled = place < tiles.lastIndex)
            if (canResize) SmallButton(if (tile.wide) "Small" else "Wide", { actions.resize(tile.id, !tile.wide) })
        }
        if (state.canUndoStep) SmallButton("Undo", actions.undoStep)
    }
    MainButton("Done", actions.done)
}
