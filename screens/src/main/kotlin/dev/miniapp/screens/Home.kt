package dev.miniapp.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Haptics
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.previousValue
import dev.miniapp.design.reducedMotion
import dev.miniapp.design.rememberHaptics
import kotlinx.coroutines.flow.first

/**
 * @param top messages above the tiles.
 * @param tileMotion lets a tile grow into its app when it opens.
 * @param pictureArea told how large each tile's picture is on this screen, in pixels, also for a tile that shows none
 * yet.
 * @param widget draws an app's own picture of its current state, for a wide tile or a small one.
 */
@Composable
fun HomeScreen(
    state: HomeState,
    actions: HomeActions,
    top: @Composable ColumnScope.() -> Unit = {},
    tileMotion: @Composable (id: String) -> Modifier = { Modifier },
    pictureArea: (id: String, wide: Boolean, size: IntSize) -> Unit = { _, _, _ -> },
    widget: @Composable (id: String, wide: Boolean) -> Unit,
) {
    val tiles = state.tiles
    BackHandler(state.arranging, actions.done)
    var across by remember { mutableIntStateOf(2) }
    val haptics = rememberHaptics()
    // With one tile in a row, both sizes look the same.
    val canResize = across > 1
    // Null while nobody looks for an app.
    var looking by rememberSaveable { mutableStateOf<String?>(null) }
    val query = looking.takeIf { !state.arranging }
    BackHandler(query != null) { looking = null }
    Frame(
        if (isShort()) "" else "Your apps",
        actions = {
            if (!state.arranging) {
                IconAction(R.drawable.ic_activity, "Activity", onClick = actions.history)
                if (!tiles.isNullOrEmpty()) {
                    IconAction(R.drawable.ic_search, "Find an app") { looking = if (looking == null) "" else null }
                }
            }
        },
        bottom = if (state.arranging) ({ ArrangeBar(state, actions, canResize, haptics) }) else null,
        bar = !state.arranging,
    ) {
        val scroll = rememberScrollState()
        // A new app is last. It is in view before its drawing arrives from the screen where it was made.
        val newIsLast = state.show != null && tiles?.lastOrNull()?.id == state.show
        ScrollToNews(state, newIsLast, scroll)
        // Outside what scrolls, so it is told wherever the tile is.
        state.whereabouts(state.moved, canResize)?.let {
            Text(
                it,
                Modifier.padding(horizontal = Space.L.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleSmall,
            )
        }
        val going = remember { Animatable(1f) }
        val held = withLastTile(state, going)
        Scrolling(modifier = Modifier.softTop(scroll), state = scroll) {
            Column(if (held == null) Modifier else Modifier.graphicsLayer { alpha = going.value }.onlyAPicture()) {
                if (query != null) {
                    val field = remember { FocusRequester() }
                    LaunchedEffect(field) { field.requestFocus() }
                    SearchBox(
                        query,
                        { looking = it },
                        Modifier.padding(bottom = Space.L.dp).focusRequester(field),
                        hint = "Find an app",
                    )
                }
                Tiles(
                    held ?: state, actions, query, across, { across = it }, newIsLast, haptics,
                    top, tileMotion, pictureArea, widget,
                )
            }
        }
    }
}

/** Brings into view what the person has not seen yet: an app that was just made, or a message above the tiles. */
@Composable
private fun ScrollToNews(state: HomeState, newIsLast: Boolean, scroll: ScrollState) {
    LaunchedEffect(state.show, newIsLast) {
        if (newIsLast) {
            snapshotFlow { scroll.maxValue }.first { it in 1..<Int.MAX_VALUE }
            scroll.scrollTo(scroll.maxValue)
        }
    }
    // A notice that is new is brought into view once. Coming back from an app keeps the place Home was left at.
    var toldSeen by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.told) {
        val told = state.told?.toString()
        if (told != null && told != toldSeen) scroll.animateScrollTo(0)
        toldSeen = told
    }
}

/**
 * Home as it was with its last tile, while that tile fades where it was. Null the rest of the time. Only then the empty
 * place says what to do.
 *
 * @param going goes from 1 to 0 while it fades.
 */
@Composable
private fun withLastTile(state: HomeState, going: Animatable<Float, *>): HomeState? {
    val before = previousValue(state)
    val still = reducedMotion()
    val empty = state.tiles?.isEmpty() == true
    var fading by remember(empty) { mutableStateOf(before.takeIf { empty && !still && it.tiles?.size == 1 }) }
    LaunchedEffect(fading) {
        if (fading == null) return@LaunchedEffect
        going.snapTo(1f)
        going.animateTo(0f, Motion.move())
        fading = null
    }
    return fading
}

/** A picture of what was there: nothing in it can be tapped or read aloud. */
internal fun Modifier.onlyAPicture() = clearAndSetSemantics { }.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

/**
 * The tiles that fit what is looked for, with [top] above them, or what to do while there are none.
 *
 * @param query null while nobody looks for an app.
 * @param newIsLast the app to show is the last one, and the screen scrolls to it by itself.
 */
@Composable
private fun ColumnScope.Tiles(
    state: HomeState,
    actions: HomeActions,
    query: String?,
    across: Int,
    onAcross: (Int) -> Unit,
    newIsLast: Boolean,
    haptics: Haptics,
    top: @Composable ColumnScope.() -> Unit,
    tileMotion: @Composable (id: String) -> Modifier,
    pictureArea: (id: String, wide: Boolean, size: IntSize) -> Unit,
    widget: @Composable (id: String, wide: Boolean) -> Unit,
) {
    val tiles = state.tiles
    if (tiles?.isEmpty() == true) EmptyBoard(actions)
    top()
    if (tiles == null) return
    val asked = query?.trim().orEmpty()
    val found = tiles.filter {
        it.name.contains(asked, ignoreCase = true) || it.line.contains(asked, ignoreCase = true)
    }
    if (found.isEmpty() && asked.isNotEmpty()) {
        Text("No app like that here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val invite = state.invite && !state.arranging && query == null && tiles.isNotEmpty()
    val draft = state.draft?.takeIf { !state.arranging && query == null }
    val density = LocalDensity.current
    val largeText = density.fontScale >= LARGE_TEXT
    val canResize = across > 1
    Board(
        (if (invite) found + INVITE else found).withDraft(draft, across),
        Modifier.onSizeChanged { onAcross(density.tilesAcross(it.width)) },
    ) { tile, modifier ->
        if (tile === INVITE) return@Board Invite(modifier, actions.make)
        if (tile.id == state.draft?.id && tiles.none { it.id == tile.id }) {
            return@Board DraftTile(tile, modifier, largeText) { actions.goOn(tile.id) }
        }
        val place = tiles.indexOf(tile)
        Tile(
            tile, place, modifier.then(tileMotion(tile.id)), largeText,
            show = tile.id == state.show && !newIsLast,
            arrives = tile.id == state.show,
            haptics = haptics,
            selected = if (state.arranging) tile.id == state.selected else null,
            actions = actions,
            changes = buildList {
                add("Access" to { actions.access(tile.id) })
                if (place > 0) add("Move earlier" to { actions.move(tile.id, -1) })
                if (place < tiles.lastIndex) add("Move later" to { actions.move(tile.id, 1) })
                if (canResize) {
                    add((if (tile.wide) "Make small" else "Make wide") to { actions.resize(tile.id, !tile.wide) })
                }
                actions.change?.let { change -> add("Change" to { change(tile.id) }) }
                actions.remove?.let { remove -> add("Remove" to { remove(tile.id) }) }
            },
            pictureArea = { pictureArea(tile.id, tile.wide || largeText, it) },
            widget = { widget(tile.id, tile.wide || largeText) },
        )
    }
}

/** Where a tile is now, for the bar and for a screen reader. */
private fun HomeState.whereabouts(id: String?, withSize: Boolean): String? {
    val place = tiles.orEmpty().indexOfFirst { it.id == id }
    val tile = tiles.orEmpty().getOrNull(place) ?: return null
    return "${tile.name}, ${place + 1} of ${tiles?.size}" + if (withSize) (if (tile.wide) ", wide" else ", small")
    else ""
}

private val INVITE = HomeTile("invite", "", "")

/** A place that is still open, so it is blue. */
@Composable
private fun Invite(modifier: Modifier, onMake: () -> Unit) = Column(
    modifier.draftFrame().tappable(onClick = onMake).heightIn(min = 150.dp).padding(Space.L.dp),
    Arrangement.SpaceBetween,
) {
    val colors = LocalPlatformColors.current
    Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(28.dp), tint = colors.draftText)
    Text(
        "Describe your own",
        Modifier.padding(top = Space.L.dp),
        style = MaterialTheme.typography.titleMedium,
        color = colors.draftText,
    )
}

@Composable
private fun EmptyBoard(actions: HomeActions) {
    // It fades in, also after the last tile has faded away.
    val there = remember { Animatable(0f) }
    LaunchedEffect(there) { there.animateTo(1f, Motion.move()) }
    Column(
        Modifier.fillMaxWidth().padding(top = Space.S.dp).graphicsLayer { alpha = there.value },
        Arrangement.spacedBy(Space.S.dp),
    ) {
        Lead("Nothing here yet")
        Text("Find an idea, or make your own.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        MainButton("Look around", actions.discover, Modifier.padding(top = Space.L.dp))
        QuietButton("Make an app", actions.make, Modifier.padding(top = Space.XS.dp))
    }
}

@Composable
private fun ArrangeBar(state: HomeState, actions: HomeActions, canResize: Boolean, haptics: Haptics) {
    val tiles = state.tiles.orEmpty()
    val place = tiles.indexOfFirst { it.id == state.selected }
    val tile = tiles.getOrNull(place)
    // The board shows where the tile is and how wide. Only a screen reader is told in words, with every move.
    val where = state.whereabouts(state.selected, canResize)
    if (tile == null || where == null) Text(
        "Tap a tile to move or resize it.",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleSmall,
    )
    else Heading(
        tile.name,
        Modifier.semantics {
            contentDescription = where
            liveRegion = LiveRegionMode.Polite
        },
        MaterialTheme.typography.titleSmall,
        maxLines = 2,
    )
    FlowRow(Modifier.padding(vertical = Space.S.dp), Arrangement.spacedBy(Space.S.dp)) {
        if (tile != null) {
            SmallButton("Earlier", {
                haptics.tick()
                actions.move(tile.id, -1)
            }, enabled = place > 0)
            SmallButton("Later", {
                haptics.tick()
                actions.move(tile.id, 1)
            }, enabled = place < tiles.lastIndex)
            if (canResize) SmallButton(
                if (tile.wide) "Small" else "Wide",
                {
                    haptics.tick()
                    actions.resize(tile.id, !tile.wide)
                },
            )
        }
        // Without opening the app, so that access can be turned off without running it.
        if (tile != null) SmallButton("Access", { actions.access(tile.id) }, "Access for ${tile.name}")
        // Changing an app starts from the app. Make is only for new ones.
        if (tile != null) actions.change?.let { change ->
            SmallButton("Change", { change(tile.id) }, "Change ${tile.name}")
        }
        if (tile != null) actions.remove?.let { remove ->
            SmallButton("Remove", { remove(tile.id) }, "Remove ${tile.name}")
        }
        if (state.canUndoStep) SmallButton("Undo", {
            haptics.tick()
            actions.undoStep()
        })
    }
    MainButton("Done", actions.done)
}
