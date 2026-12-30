package dev.miniapp.screens

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Motion
import dev.miniapp.design.Space
import dev.miniapp.design.previousValue
import dev.miniapp.design.reducedMotion

/**
 * Puts the unfinished app into the first place that would stay open beside a small tile, or at the end. So it is near
 * the top without moving any tile that the person arranged.
 */
internal fun List<HomeTile>.withDraft(draft: HomeTile?, across: Int): List<HomeTile> {
    if (draft == null) return this
    var free = across
    for ((i, tile) in withIndex()) {
        val needs = tile.places(across)
        if (needs > free) {
            if (free > 0) return take(i) + draft + drop(i)
            free = across
        }
        free -= needs
    }
    return this + draft
}

/** The narrowest a small tile gets while another fits beside it. */
private val SMALL_TILE = 150.dp

/** As many small tiles side by side as fit. Large text needs the whole width, whatever size was chosen. */
internal fun Density.tilesAcross(width: Int): Int {
    if (fontScale >= LARGE_TEXT) return 1
    val gap = Space.M.dp.roundToPx()
    return ((width + gap) / (SMALL_TILE.roundToPx() + gap)).coerceAtLeast(1)
}

/** How many small tiles would stand in its place. */
private fun HomeTile.places(across: Int) = if (wide) minOf(2, across) else 1

/** Which tiles stand side by side. No tile moves up into a gap. */
internal fun List<HomeTile>.inRows(across: Int): List<IntRange> {
    val rows = mutableListOf<IntRange>()
    var next = 0
    while (next < size) {
        var free = across
        var end = next
        while (end < size && get(end).places(across) <= free) free -= get(end++).places(across)
        rows += next until end
        next = end
    }
    return rows
}

/**
 * Rows of small tiles. A wide one takes the place of two, and no tile moves up into a gap. Each is as high as the
 * highest in its row. Tiles glide to a new place. One that is gone fades where it was, while the others close the gap.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Board(tiles: List<HomeTile>, modifier: Modifier, tile: @Composable (HomeTile, Modifier) -> Unit) =
    LookaheadScope {
        val here = tiles.map { it.id }.toSet()
        val before = previousValue(tiles)
        var fading by remember { mutableStateOf(emptyList<HomeTile>()) }
        // Only where the others stay. A board that is replaced whole has nothing to close up.
        val left = if (tiles.isEmpty()) emptyList()
        else before.filter { old -> old.id !in here && fading.none { it.id == old.id } }
        val gone = fading.filter { it.id !in here } + left
        SideEffect { fading = gone }
        // Where each tile was last placed, for the ones that leave.
        val places = remember { mutableMapOf<String, IntRect>() }
        val still = reducedMotion()
        Layout({
            for (item in tiles + gone) key(item.id) {
                val leaves = item.id !in here
                val shown = remember { Animatable(1f) }
                if (leaves) LaunchedEffect(Unit) {
                    shown.animateTo(0f, Motion.move())
                    fading -= item
                    places.remove(item.id)
                }
                // The same box in both cases, so a tile that leaves keeps its picture.
                // A tile that glides is done once it is within a pixel, so nothing creeps on after it looks still.
                // With animations turned off it is in its new place at once: the glide would hold it back for a frame.
                Box(
                    if (leaves) Modifier.graphicsLayer { alpha = shown.value }.onlyAPicture()
                    else if (still) Modifier
                    else Modifier.animateBounds(
                        this@LookaheadScope,
                        boundsTransform = { _, _ -> Motion.settle(Rect.VisibilityThreshold) },
                    ),
                    propagateMinConstraints = true,
                ) { tile(item, Modifier) }
            }
        }, modifier.fillMaxWidth()) { parts, space -> placeTiles(tiles, gone, places, parts, space) }
    }

/**
 * Measures the [parts] of a board and says where they go.
 *
 * @param parts of [tiles] and then of the ones that are [gone].
 * @param places where each tile was last placed. It is brought up to date.
 */
private fun MeasureScope.placeTiles(
    tiles: List<HomeTile>,
    gone: List<HomeTile>,
    places: MutableMap<String, IntRect>,
    parts: List<Measurable>,
    space: Constraints,
): MeasureResult {
    val gap = Space.M.dp.roundToPx()
    // The words of one row must not look as if they belonged to the pictures below them.
    val between = Space.L.dp.roundToPx()
    val full = space.maxWidth
    val across = tilesAcross(full)
    val small = (full - gap * (across - 1)) / across
    fun widthOf(tile: HomeTile) = tile.places(across).let { if (it == across) full else small * it + gap * (it - 1) }
    val placed = mutableListOf<Triple<Placeable, Int, Int>>()
    var y = 0
    for (row in tiles.inRows(across)) {
        val height = row.maxOf { parts[it].minIntrinsicHeight(widthOf(tiles[it])) }
        var x = 0
        for (i in row) {
            val width = widthOf(tiles[i])
            placed += Triple(parts[i].measure(Constraints.fixed(width, height)), x, y)
            places[tiles[i].id] = IntRect(x, y, x + width, y + height)
            x += width + gap
        }
        y += height + between
    }
    // Under the others, and they take no room.
    val fading = gone.mapIndexedNotNull { i, item ->
        places[item.id]?.let { parts[tiles.size + i].measure(Constraints.fixed(it.width, it.height)) to it }
    }
    return layout(full, (y - between).coerceAtLeast(0)) {
        for ((part, was) in fading) part.placeRelative(was.left, was.top, zIndex = -1f)
        for ((part, x, top) in placed) part.placeRelative(x, top)
    }
}
