package dev.miniapp.screens

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Haptics
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.QuietButton
import dev.miniapp.design.reducedMotion
import dev.miniapp.design.rememberHaptics
import dev.miniapp.design.Space
import kotlinx.coroutines.flow.first

/** A button in the picture of an app's widget. Where it is counts in parts of the picture, from 0 to 1. [round] 1 is a circle or a pill. */
data class TileButton(val name: String, val label: String, val left: Float, val top: Float, val width: Float, val height: Float, val round: Float)

/** What a tile's widget is doing. The platform says this in words, never the widget. */
enum class TileStatus { READY, STARTING, CHANGED, UPDATING, STOPPED, DRAFT }

/** @param line what is true about the app now: what its widget says it shows, such as "Today is empty". */
data class HomeTile(
    val id: String,
    val name: String,
    val line: String,
    val wide: Boolean = false,
    val status: TileStatus = TileStatus.READY,
    /** True while the tile says [line] where its picture would be. It is then not said a second time under the name. */
    val lineAbove: Boolean = false,
    /** The buttons in the picture. While tiles are arranged they do nothing. */
    val buttons: List<TileButton> = emptyList(),
    /** The name of the one that was tapped and isn't saved yet. */
    val pressed: String? = null,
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
    /** The newest app that is still being made, with where it stands as its line. It opens its chat. */
    val draft: HomeTile? = null,
    /** The tile that a screen reader's action has just changed. Its new place is told. */
    val moved: String? = null,
    /** What is told above the tiles. When it changes, the screen goes back to the top. */
    val told: Any? = null,
)

class HomeActions(
    val open: (String) -> Unit,
    val access: (String) -> Unit,
    val make: () -> Unit,
    val discover: () -> Unit,
    val history: () -> Unit,
    /** Starts arranging, with the tile that was held selected. */
    val arrange: (String) -> Unit,
    val select: (String) -> Unit,
    /** Moves a tile this many places. */
    val move: (String, Int) -> Unit,
    val resize: (String, Boolean) -> Unit,
    val undoStep: () -> Unit,
    val done: () -> Unit,
    /** Asks whether to remove an app. Without it, removing isn't offered. */
    val remove: ((String) -> Unit)? = null,
    /** Opens the chat that the app was made in, to change it. Without it, changing isn't offered. */
    val change: ((String) -> Unit)? = null,
    /** Goes on with the app that is still being made. */
    val goOn: (String) -> Unit = {},
    /** A tap on a button in an app's picture: the tile and the button's name. */
    val press: (id: String, name: String) -> Unit = { _, _ -> },
)

/** @param widget draws an app's own picture of its current state, for a wide tile or a small one. */
@Composable
fun HomeScreen(
    state: HomeState,
    actions: HomeActions,
    /** Messages above the tiles. */
    top: @Composable ColumnScope.() -> Unit = {},
    /** Lets a tile grow into its app when it opens. */
    tileMotion: @Composable (id: String) -> Modifier = { Modifier },
    /** Told how large each tile's picture is on this screen, in pixels, also for a tile that shows none yet. */
    pictureArea: (id: String, wide: Boolean, size: IntSize) -> Unit = { _, _, _ -> },
    widget: @Composable (id: String, wide: Boolean) -> Unit,
) {
    val tiles = state.tiles
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT
    BackHandler(state.arranging, actions.done)
    val density = LocalDensity.current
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
                if (!tiles.isNullOrEmpty()) IconAction(R.drawable.ic_search, "Find an app") { looking = if (looking == null) "" else null }
            }
        },
        bottom = if (state.arranging) ({ ArrangeBar(state, actions, canResize, haptics) }) else null,
        bar = !state.arranging,
    ) {
        val scroll = rememberScrollState()
        // A new app is last. It is in view before its drawing arrives from the screen where it was made.
        val new = state.show != null && tiles?.lastOrNull()?.id == state.show
        LaunchedEffect(state.show, new) { if (new) { snapshotFlow { scroll.maxValue }.first { it in 1..<Int.MAX_VALUE }; scroll.scrollTo(scroll.maxValue) } }
        // A notice that is new is brought into view once. Coming back from an app keeps the place Home was left at.
        var toldSeen by rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(state.told) {
            val told = state.told?.toString()
            if (told != null && told != toldSeen) scroll.animateScrollTo(0)
            toldSeen = told
        }
        // Outside what scrolls, so it is told wherever the tile is.
        state.whereabouts(state.moved, canResize)?.let { Text(it, Modifier.padding(horizontal = Space.L.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleSmall) }
        // The last tile fades where it was. Only then the empty place says what to do.
        val still = reducedMotion()
        val before = remember { arrayOf(state) }
        var last by remember { mutableStateOf<HomeState?>(null) }
        if (before[0] != state) {
            if (!still && tiles?.isEmpty() == true && before[0].tiles?.size == 1) last = before[0] else if (!tiles.isNullOrEmpty()) last = null
            before[0] = state
        }
        val going = remember { Animatable(1f) }
        LaunchedEffect(last) {
            if (last == null) return@LaunchedEffect
            going.snapTo(1f)
            going.animateTo(0f, Motion.move())
            last = null
        }
        val held = last
        val now = held ?: state
        val shown = now.tiles
        Scrolling(modifier = Modifier.softTop(scroll), state = scroll) {
            // What fades is only a picture of what was there: nothing in it can be tapped or read aloud.
            Column(
                if (held == null) Modifier else Modifier.graphicsLayer { alpha = going.value }.clearAndSetSemantics { }.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                },
            ) {
                if (query != null) {
                    val field = remember { FocusRequester() }
                    LaunchedEffect(field) { field.requestFocus() }
                    SearchBox(query, { looking = it }, Modifier.padding(bottom = Space.L.dp).focusRequester(field), hint = "Find an app")
                }
                if (shown?.isEmpty() == true) EmptyBoard(actions)
                top()
                val asked = query?.trim().orEmpty()
                val found = shown?.filter { it.name.contains(asked, ignoreCase = true) || it.line.contains(asked, ignoreCase = true) }
                if (found?.isEmpty() == true && asked.isNotEmpty()) Text("No app like that here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                val invite = now.invite && !now.arranging && query == null && !shown.isNullOrEmpty()
                val draft = now.draft?.takeIf { !now.arranging && query == null }
                if (found != null) Board((if (invite) found + INVITE else found).withDraft(draft, across), Modifier.onSizeChanged { across = density.tilesAcross(it.width) }) { tile, modifier ->
                    if (tile === INVITE) return@Board Invite(modifier, actions.make)
                    if (tile.id == now.draft?.id && shown.none { it.id == tile.id }) return@Board DraftTile(tile, modifier, largeText) { actions.goOn(tile.id) }
                    val place = shown.indexOf(tile)
                    Tile(
                        tile, place, modifier.then(tileMotion(tile.id)), largeText,
                        show = tile.id == now.show && !new,
                        arrives = tile.id == now.show,
                        haptics = haptics,
                        selected = if (now.arranging) tile.id == now.selected else null,
                        actions = actions,
                        changes = buildList {
                            add("Access" to { actions.access(tile.id) })
                            if (place > 0) add("Move earlier" to { actions.move(tile.id, -1) })
                            if (place < shown.lastIndex) add("Move later" to { actions.move(tile.id, 1) })
                            if (canResize) add((if (tile.wide) "Make small" else "Make wide") to { actions.resize(tile.id, !tile.wide) })
                            actions.change?.let { change -> add("Change" to { change(tile.id) }) }
                            actions.remove?.let { remove -> add("Remove" to { remove(tile.id) }) }
                        },
                        pictureArea = { pictureArea(tile.id, tile.wide || largeText, it) },
                        widget = { widget(tile.id, tile.wide || largeText) },
                    )
                }
            }
        }
    }
}

/** Where a tile is now, for the bar and for a screen reader. */
private fun HomeState.whereabouts(id: String?, withSize: Boolean): String? {
    val place = tiles.orEmpty().indexOfFirst { it.id == id }
    val tile = tiles.orEmpty().getOrNull(place) ?: return null
    return "${tile.name}, ${place + 1} of ${tiles?.size}" + if (withSize) (if (tile.wide) ", wide" else ", small") else ""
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
private fun Density.tilesAcross(width: Int): Int {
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
private fun Board(tiles: List<HomeTile>, modifier: Modifier, tile: @Composable (HomeTile, Modifier) -> Unit) =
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

@Composable
private fun Tile(
    tile: HomeTile,
    place: Int,
    modifier: Modifier,
    largeText: Boolean,
    show: Boolean,
    selected: Boolean?,
    actions: HomeActions,
    changes: List<Pair<String, () -> Unit>>,
    /** True for an app that was just installed. It lands once. */
    arrives: Boolean = false,
    haptics: Haptics? = null,
    pictureArea: (IntSize) -> Unit = {},
    widget: @Composable () -> Unit,
) {
    val colors = LocalPlatformColors.current
    val draft = tile.status == TileStatus.DRAFT
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(show, selected, tile.wide, place) { if (show || selected == true) view.bringIntoView() }
    val shape = MaterialTheme.shapes.large
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    // It follows the finger, and turns back at once if the finger leaves.
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, Motion.tap(), label = "press")
    // Saved, so that turning the phone doesn't let it land again.
    var landed by rememberSaveable { mutableStateOf(false) }
    val landing = remember { Animatable(if (arrives && !landed) 0f else 1f) }
    LaunchedEffect(arrives) {
        if (!arrives || landed) return@LaunchedEffect
        landed = true
        haptics?.confirm()
        landing.snapTo(0f)
        landing.animateTo(1f, Motion.lively())
    }
    val hold = { haptics?.lift(); actions.arrange(tile.id) }
    val press = Modifier.combinedClickable(
        interactionSource = touch,
        indication = null,
        role = Role.Button,
        onClickLabel = if (selected == null) "Open" else "Select",
        onLongClickLabel = if (selected == null) "Arrange" else null,
        onLongClick = if (selected == null) hold else null,
        // The tile gives its own, so that picking one up always feels the same.
        hapticFeedbackEnabled = haptics == null,
        onClick = { if (selected == null) actions.open(tile.id) else { if (selected == false) haptics?.tick(); actions.select(tile.id) } },
    ).semantics {
        customActions = changes.map { (label, change) -> CustomAccessibilityAction(label) { change(); true } }
        if (selected != null) this.selected = selected
    }
    val edge = when {
        selected == true -> 3.dp
        tile.status == TileStatus.CHANGED -> 2.5.dp
        else -> null
    }
    Column(
        modifier.bringIntoViewRequester(view)
            .graphicsLayer {
                val size = scale * (0.86f + 0.14f * landing.value)
                scaleX = size
                scaleY = size
                alpha = landing.value.coerceIn(0f, 1f)
            }
            .then(press),
    ) {
        // The picture is the tile. There is no card around it, and its words stand below it on the board.
        Box(
            Modifier.fillMaxWidth().height(pictureHeight(tile.wide, largeText))
                .then(if (draft) Modifier.draftFrame() else Modifier.clip(shape).background(colors.sheet))
                .then(if (edge != null) Modifier.border(edge, colors.ink, shape) else Modifier)
                .onSizeChanged(pictureArea),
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
                else -> {
                    widget()
                    if (selected == null && tile.status == TileStatus.READY) TileButtons(tile, hold) { haptics?.tick(); actions.press(tile.id, it) }
                }
            }
        }
        val status = when (tile.status) {
            TileStatus.STARTING -> "Starting…"
            TileStatus.UPDATING -> "Updating…"
            TileStatus.CHANGED -> "Just changed"
            else -> null
        }
        // Said large above already. It keeps its room, so nothing moves when a picture arrives, and a screen reader
        // still hears it with the name.
        TileWords(tile.name, status ?: tile.line, draft, hidden = status == null && tile.lineAbove)
    }
}

private fun pictureHeight(wide: Boolean, largeText: Boolean) = if (largeText) 186.dp else if (wide) 176.dp else 136.dp

/** The name of a tile and one line about it, on the board itself. */
@Composable
private fun TileWords(name: String, line: String, draft: Boolean, hidden: Boolean = false) = Column(Modifier.fillMaxWidth().padding(start = 2.dp, top = 7.dp, end = 2.dp)) {
    val colors = LocalPlatformColors.current
    Text(name, style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp, lineHeight = 19.sp), color = if (draft) colors.draftText else colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(
        line, if (hidden) Modifier.drawWithContent { } else Modifier, style = MaterialTheme.typography.bodySmall,
        color = if (draft) colors.draftText else colors.inkSoft, maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

/** An app that is still being made. It is blue, drawn in lines that run past its corners, and leads to its chat. */
@Composable
private fun DraftTile(tile: HomeTile, modifier: Modifier, largeText: Boolean, onOpen: () -> Unit) = Column(modifier.tappable(onClick = onOpen)) {
    val colors = LocalPlatformColors.current
    Box(Modifier.fillMaxWidth().height(pictureHeight(tile.wide, largeText)).draftFrame()) {
        Icon(painterResource(R.drawable.sketch_plant), null, Modifier.align(Alignment.Center).padding(Space.L.dp).fillMaxHeight().aspectRatio(1f), tint = colors.draftText)
        Text("Draft", Modifier.align(Alignment.BottomEnd).padding(horizontal = Space.S.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = colors.draftText)
    }
    TileWords(tile.name, tile.line, draft = true)
}

/**
 * See-through buttons over the ones in the picture. The tile around them still opens the app, and holding a button is
 * holding the tile, so it never saves anything.
 */
@Composable
private fun TileButtons(tile: HomeTile, onHold: () -> Unit, onPress: (String) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    for (button in tile.buttons) {
        val wide = maxWidth * button.width
        val high = maxHeight * button.height
        val busy = tile.pressed == button.name
        Box(
            Modifier.offset(maxWidth * button.left, maxHeight * button.top).size(wide, high)
                .clip(RoundedCornerShape(minOf(wide, high) / 2 * button.round))
                .background(if (busy) Color.Gray.copy(alpha = 0.35f) else Color.Transparent)
                .combinedClickable(
                    enabled = tile.pressed == null, role = Role.Button, hapticFeedbackEnabled = false,
                    onLongClickLabel = "Arrange", onLongClick = onHold,
                ) { onPress(button.name) }
                .semantics { contentDescription = button.label },
        )
    }
}

@Composable
private fun ArrangeBar(state: HomeState, actions: HomeActions, canResize: Boolean, haptics: Haptics) {
    val tiles = state.tiles.orEmpty()
    val place = tiles.indexOfFirst { it.id == state.selected }
    val tile = tiles.getOrNull(place)
    // The board shows where the tile is and how wide. Only a screen reader is told in words, with every move.
    val where = state.whereabouts(state.selected, canResize)
    if (tile == null || where == null) Text("Tap a tile to move or resize it.", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleSmall)
    else Heading(
        tile.name, Modifier.semantics { contentDescription = where; liveRegion = LiveRegionMode.Polite },
        MaterialTheme.typography.titleSmall, maxLines = 2,
    )
    FlowRow(Modifier.padding(vertical = Space.S.dp), Arrangement.spacedBy(Space.S.dp)) {
        if (tile != null) {
            SmallButton("Earlier", { haptics.tick(); actions.move(tile.id, -1) }, enabled = place > 0)
            SmallButton("Later", { haptics.tick(); actions.move(tile.id, 1) }, enabled = place < tiles.lastIndex)
            if (canResize) SmallButton(if (tile.wide) "Small" else "Wide", { haptics.tick(); actions.resize(tile.id, !tile.wide) })
        }
        // Without opening the app, so that access can be turned off without running it.
        if (tile != null) SmallButton("Access", { actions.access(tile.id) }, "Access for ${tile.name}")
        // Changing an app starts from the app. Make is only for new ones.
        if (tile != null) actions.change?.let { change -> SmallButton("Change", { change(tile.id) }, "Change ${tile.name}") }
        if (tile != null) actions.remove?.let { remove -> SmallButton("Remove", { remove(tile.id) }, "Remove ${tile.name}") }
        if (state.canUndoStep) SmallButton("Undo", { haptics.tick(); actions.undoStep() })
    }
    MainButton("Done", actions.done)
}
