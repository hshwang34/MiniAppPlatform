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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Motion
import dev.miniapp.design.Space
import dev.miniapp.design.reducedMotion

/**
 * Puts the unfinished app into the first place that would stay open beside a small tile, or at the end. So it is near
 * the top without moving any tile that the person arranged.
 */
internal fun List<HomeTile>.withDraft(draft: HomeTile?, across: Int): List<HomeTile> {
    if (draft == null) return this
    var free = across
    for ((i, tile) in withIndex()) {
        val needs = if (tile.wide) minOf(2, across) else 1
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

/**
 * Rows of small tiles. A wide one takes the place of two, and no tile moves up into a gap. Each is as high as the
 * highest in its row. Tiles glide to a new place. One that is gone fades where it was, while the others close the gap.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Board(tiles: List<HomeTile>, modifier: Modifier, tile: @Composable (HomeTile, Modifier) -> Unit) =
    LookaheadScope {
        val before = remember { arrayOf(tiles) }
        val leaving = remember { mutableStateListOf<HomeTile>() }
        if (before[0] !== tiles) {
            val here = tiles.map { it.id }.toSet()
            leaving.removeAll { it.id in here }
            // Only where the others stay. A board that is replaced whole has nothing to close up.
            if (tiles.isNotEmpty()) leaving += before[0].filter { old -> old.id !in here && leaving.none { it.id == old.id } }
            before[0] = tiles
        }
        // Where each tile was last placed, for the ones that leave.
        val places = remember { mutableMapOf<String, IntRect>() }
        val gone = leaving.toList()
        val still = reducedMotion()
        Layout({
            val here = tiles.map { it.id }.toSet()
            for (item in tiles + gone) key(item.id) {
                val left = item.id !in here
                val shown = remember { Animatable(1f) }
                if (left) LaunchedEffect(Unit) {
                    shown.animateTo(0f, Motion.move())
                    leaving.remove(item)
                    places.remove(item.id)
                }
                // The same box in both cases, so a tile that leaves keeps its picture. Then it is only a picture of
                // what was there: nothing in it can be tapped or read aloud.
                // A tile that glides is done once it is within a pixel, so nothing creeps on after it looks still.
                // With animations turned off it is in its new place at once: the glide would hold it back for a frame.
                Box(
                    if (!left && still) Modifier
                    else if (!left) Modifier.animateBounds(this@LookaheadScope, boundsTransform = { _, _ -> Motion.settle(Rect.VisibilityThreshold) })
                    else Modifier.graphicsLayer { alpha = shown.value }.clearAndSetSemantics { }.pointerInput(Unit) {
                        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                    },
                    propagateMinConstraints = true,
                ) { tile(item, Modifier) }
            }
        }, modifier.fillMaxWidth()) { parts, space ->
            val gap = Space.M.dp.roundToPx()
            // The words of one row must not look as if they belonged to the pictures below them.
            val between = Space.L.dp.roundToPx()
            val full = space.maxWidth
            val placed = mutableListOf<Triple<Placeable, Int, Int>>()
            var y = 0
            var next = 0
            val across = tilesAcross(full)
            val small = (full - gap * (across - 1)) / across
            fun places(item: HomeTile) = if (item.wide) minOf(2, across) else 1
            while (next < tiles.size) {
                var free = across
                var end = next
                while (end < tiles.size && places(tiles[end]) <= free) free -= places(tiles[end++])
                val row = (next until end).map { parts[it] to places(tiles[it]).let { n -> if (n == across) full else small * n + gap * (n - 1) } }
                val height = row.maxOf { (part, width) -> part.minIntrinsicHeight(width) }
                var x = 0
                for ((i, one) in row.withIndex()) {
                    val (part, width) = one
                    placed += Triple(part.measure(Constraints.fixed(width, height)), x, y)
                    places[tiles[next + i].id] = IntRect(x, y, x + width, y + height)
                    x += width + gap
                }
                y += height + between
                next = end
            }
            // Under the others, and they take no room.
            val fading = gone.mapIndexedNotNull { i, item ->
                places[item.id]?.let { parts[tiles.size + i].measure(Constraints.fixed(it.width, it.height)) to it }
            }
            layout(full, (y - between).coerceAtLeast(0)) {
                for ((part, was) in fading) part.placeRelative(was.left, was.top, zIndex = -1f)
                for ((part, x, top) in placed) part.placeRelative(x, top)
            }
        }
    }
