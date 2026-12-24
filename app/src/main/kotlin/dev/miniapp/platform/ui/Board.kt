package dev.miniapp.platform.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.miniapp.core.BoardApp
import dev.miniapp.core.TileSize
import dev.miniapp.core.rows
import dev.miniapp.design.IconAction
import dev.miniapp.design.MainButton
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.R

/** What a person can do to one tile without dragging it. */
class TileChanges(val earlier: () -> Unit, val later: () -> Unit, val resize: (TileSize) -> Unit)

/** As many small tiles side by side as fit. Large text needs the whole width, whatever size was chosen. */
internal fun Density.tilesAcross(width: Int): Int {
    if (fontScale >= LARGE_TEXT) return 1
    val gap = GAP.roundToPx()
    return ((width + gap) / (SMALL_TILE.roundToPx() + gap)).coerceAtLeast(1)
}

/**
 * Every app's tile, in rows. Each tile is as high as the highest one in its row.
 *
 * This is one layout, not a lazy list of rows. A tile stays the same node when it moves to another row, so
 * a screen reader stays on it.
 */
@Composable
fun BoardTiles(apps: List<BoardApp>, modifier: Modifier = Modifier, tile: @Composable (BoardApp) -> Unit) =
    Layout({ for (item in apps) key(item.app.appId) { tile(item) } }, modifier) { tiles, space ->
        val gap = GAP.roundToPx()
        val across = tilesAcross(space.maxWidth)
        val small = (space.maxWidth - gap * (across - 1)) / across
        val placed = mutableListOf<Triple<Placeable, Int, Int>>()
        val waiting = tiles.iterator()
        var y = 0
        for (row in apps.rows(across * TileSize.SMALL.columns)) {
            val widths = row.map { item ->
                val count = (item.size.columns / TileSize.SMALL.columns).coerceAtMost(across)
                if (count == across) space.maxWidth else small * count + gap * (count - 1)
            }
            val inRow = row.map { waiting.next() }
            val height = inRow.zip(widths).maxOf { (tile, width) -> tile.minIntrinsicHeight(width) }
            var x = 0
            inRow.zip(widths).forEach { (tile, width) ->
                placed += Triple(tile.measure(Constraints.fixed(width, height)), x, y)
                x += width + gap
            }
            y += height + gap
        }
        layout(space.maxWidth, (y - gap).coerceAtLeast(0)) {
            for ((tile, x, top) in placed) tile.placeRelative(x, top)
        }
    }

/**
 * Only what is true and known. A picture has to come from the app itself, which can't supply one yet.
 *
 * @param place counted from 0, of [count] tiles.
 * @param selected null unless the Board is being arranged. Then a tap selects the tile and nothing opens.
 */
@Composable
fun AppTile(
    item: BoardApp,
    place: Int,
    count: Int,
    canResize: Boolean,
    selected: Boolean?,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onAccess: () -> Unit,
    changes: TileChanges,
) {
    val view = remember { BringIntoViewRequester() }
    // Also when arranging ends, because the bar below changes its height.
    LaunchedEffect(place, item.size, selected) { if (selected == true) view.bringIntoView() }
    val actions = buildList {
        fun add(label: String, change: () -> Unit) = add(CustomAccessibilityAction(label) { change(); true })
        if (place > 0) add("Move earlier", changes.earlier)
        if (place < count - 1) add("Move later", changes.later)
        if (canResize) add(if (item.size == TileSize.WIDE) "Make small" else "Make wide") {
            changes.resize(item.size.other())
        }
    }
    val shape = MaterialTheme.shapes.large
    Surface(
        Modifier.bringIntoViewRequester(view).clip(shape)
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (selected == null) "Open" else "Select",
                onLongClickLabel = if (selected == null) "Arrange" else null,
                onLongClick = if (selected == null) onHold else null,
                onClick = onTap,
            )
            .semantics {
                customActions = actions
                if (selected != null) this.selected = selected
            },
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = if (selected == true) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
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
            if (selected == null) Box(Modifier.align(Alignment.End)) {
                IconAction(R.drawable.ic_access, "Access for ${item.app.name}", onAccess)
            }
        }
    }
}

/** Takes the place of the main buttons while the Board is being arranged. */
@Composable
fun ArrangeBar(
    item: BoardApp?,
    place: Int,
    count: Int,
    canResize: Boolean,
    changes: TileChanges?,
    onUndo: (() -> Unit)?,
    onDone: () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
    Text(
        if (item == null) "Tap a tile to move or resize it." else item.whereabouts(place, count, canResize),
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleSmall,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp)) {
        if (item != null && changes != null) {
            SmallButton("Earlier", changes.earlier, enabled = place > 0)
            SmallButton("Later", changes.later, enabled = place < count - 1)
            if (canResize) SmallButton(if (item.size == TileSize.WIDE) "Small" else "Wide", { changes.resize(item.size.other()) })
        }
        if (onUndo != null) SmallButton("Undo", onUndo)
    }
    MainButton("Done", onDone)
}

/** Where a tile is now, for the bar and for a screen reader. */
fun BoardApp.whereabouts(place: Int, count: Int, withSize: Boolean): String =
    "${app.name}, ${place + 1} of $count" + if (withSize) ", ${size.name.lowercase()}" else ""

private fun TileSize.other() = if (this == TileSize.WIDE) TileSize.SMALL else TileSize.WIDE

private val GAP = Space.M.dp

/** The narrowest a small tile gets while another fits beside it. */
private val SMALL_TILE = 150.dp
