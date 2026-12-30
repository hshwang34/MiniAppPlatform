package dev.miniapp.screens

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

/** How much bigger the app in the middle is. */
private const val FOCUS_SCALE = 1.5f

/** False if the person turned animations off, or finds things by touch. */
@Composable
internal fun mayMove(): Boolean {
    val touch = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    var still by remember { mutableStateOf(touch.isTouchExplorationEnabled) }
    LaunchedEffect(Unit) { if (currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f) still = true }
    return !still
}

/**
 * A wall of apps that drifts by. It stops under the finger and can be dragged.
 *
 * @param focus an app that comes forward while the others step back.
 * @param parting the words in an empty space that opens in the middle, or null.
 * @param drafts apps that are still drawings, besides the ones the gallery is drawing itself.
 * @param covered how much of the bottom is under something else.
 * @param art draws an app. The second value is false while it is a drawing.
 */
@Composable
fun Gallery(
    pieces: List<Piece>,
    state: GalleryState,
    focus: String?,
    parting: String?,
    drafts: Set<String>,
    covered: Int,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    art: @Composable (String, Boolean) -> Unit,
) = BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
    val density = LocalDensity.current
    val width = constraints.maxWidth.toFloat()
    val wall = remember(pieces, width) { Wall(pieces, width, with(density) { Space.S.dp.toPx() }) }
    val center = (constraints.maxHeight - covered) / 2f
    SideEffect { state.shown(wall, center) }
    val apart = focus != null || parting != null
    Drift(state, moving = !apart && !state.held && mayMove())

    // What is in the middle stays there until the wall has closed again.
    val middle = if (parting != null) Middle(null, parting) else if (focus != null) Middle(focus, null) else null
    var last by remember { mutableStateOf(middle) }
    SideEffect { if (middle != null) last = middle }
    val inMiddle = middle ?: last
    // A spring, so that another tap on the way turns it around from where it is.
    val part = animateFloatAsState(if (apart) 1f else 0f, Motion.settle(), label = "apart") {
        if (it == 0f) last = null
    }

    val spread = Spread(wall, center, part)
    val sketched = state.draftsAmong(pieces)
    val open by rememberUpdatedState(onOpen)
    Box(Modifier.fillMaxSize().movedByFinger(state, enabled = !apart)) {
        pieces.forEachIndexed { i, piece ->
            key(piece.id) {
                val front = piece.id == inMiddle?.piece
                val made = piece.id == state.making
                val draft = made || piece.id in drafts || piece.id in sketched && (!front || state.ideas != null)
                Box(
                    Modifier.zIndex(if (front) 2f else if (piece.mine) 1f else 0f)
                        .graphicsLayer {
                            if (front) comeForward(spread, i, state.offset) else stepBack(spread, i, state.offset)
                        }
                        .onGloballyPositioned { state.place(piece.id, it) }
                        .size(with(density) { wall.column.toDp() }, with(density) { wall.heights[i].toDp() }),
                ) {
                    PieceCard(
                        piece,
                        state,
                        draft,
                        made,
                        canOpen = !apart || front && !piece.mine,
                        onOpen = { open(piece.id) },
                    ) { art(piece.id, !draft) }
                    if (piece.mine) ByYou(Modifier.align(Alignment.BottomCenter).offset(y = 11.dp))
                }
            }
        }
        inMiddle?.words?.let { EmptySpace(it, state, spread) }
    }
}

/** What the wall opens for: an app that comes forward, or words in an empty space. */
private data class Middle(val piece: String?, val words: String?)

/** Lets the wall drift by while it is [moving]. */
@Composable
private fun Drift(state: GalleryState, moving: Boolean) {
    val density = LocalDensity.current
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val speed = with(density) { 20.dp.toPx() } / 1000
        var last = -1L
        while (true) withInfiniteAnimationFrameMillis { now ->
            if (last >= 0) state.offset -= (now - last).coerceAtMost(48) * speed
            last = now
        }
    }
}

/** The wall stops under the finger, can be dragged up and down, and goes on a little when it is let go. */
@Composable
private fun Modifier.movedByFinger(state: GalleryState, enabled: Boolean): Modifier {
    val scope = rememberCoroutineScope()
    val drag = rememberDraggableState { state.offset += it }
    return pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            state.held = true
            try {
                do { val event = awaitPointerEvent() } while (event.changes.any { it.pressed })
            } finally {
                state.held = false
            }
        }
    }.draggable(
        drag,
        Orientation.Vertical,
        enabled = enabled,
        onDragStopped = { speed ->
            scope.launch {
                var last = 0f
                AnimationState(0f, speed).animateDecay(exponentialDecay(1.6f)) {
                    if (state.held) cancelAnimation()
                    else {
                        state.offset += value - last
                        last = value
                    }
                }
            }
        },
    )
}

/** How the wall makes room in its middle. [part] is 0 while it is closed and 1 once it stands apart. */
private class Spread(val wall: Wall, val center: Float, part: State<Float>) {
    val part by part
}

private fun GraphicsLayerScope.comeForward(to: Spread, i: Int, offset: Float) {
    val wall = to.wall
    val at = wall.at(i, offset)
    translationX = at.x + ((wall.width - wall.column) / 2 - at.x) * to.part
    translationY = at.y + (to.center - wall.heights[i] / 2 - at.y) * to.part
    scaleX = 1 + (FOCUS_SCALE - 1) * to.part
    scaleY = scaleX
}

private fun GraphicsLayerScope.stepBack(from: Spread, i: Int, offset: Float) {
    val wall = from.wall
    val at = wall.at(i, offset)
    val above = at.y + wall.heights[i] / 2 < from.center
    val far = if (i % COLUMNS == 1) wall.column * 1.4f else 14.dp.toPx()
    translationX = at.x + (i % COLUMNS - 1) * wall.column * 0.46f * from.part
    translationY = at.y + (if (above) -1 else 1) * far * from.part
    alpha = 1 - 0.68f * from.part
}

/** One app on the wall. While it is [made] in front of the person, its sentence is on it and its picture is drawn. */
@Composable
private fun PieceCard(
    piece: Piece,
    state: GalleryState,
    draft: Boolean,
    made: Boolean,
    canOpen: Boolean,
    onOpen: () -> Unit,
    art: @Composable () -> Unit,
) {
    val colors = LocalPlatformColors.current
    val corner by animateDpAsState(if (draft) 0.dp else 18.dp, Motion.inkIn(), label = "corner")
    val shape = RoundedCornerShape(corner)
    val idea = state.ideas?.contains(piece.id) == true
    val from = if (idea) "an idea" else piece.maker?.let { "by $it" } ?: "ready to try"
    Box(
        Modifier.fillMaxSize().clip(shape)
            .then(if (draft) Modifier.border(Size.DRAFT_STROKE.dp, colors.draftLine, shape) else Modifier)
            .clickable(canOpen, if (idea) "See the idea" else "Try it", Role.Button, onClick = onOpen)
            .semantics {
                contentDescription = "${piece.name}, $from." + if (piece.words.isEmpty()) "" else " “${piece.words}”"
            },
    ) {
        val sketch = if (made) Modifier.drawnFromTheTop(state) else Modifier
        Box(Modifier.fillMaxSize().clearAndSetSemantics { }.then(sketch)) { art() }
        if (made) Text(
            piece.words.take(state.written),
            Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = 1 - state.drawn.value }.padding(10.dp),
            color = colors.draftText,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** While an app is made, its picture is drawn from the top down, behind a pencil line. */
@Composable
private fun Modifier.drawnFromTheTop(state: GalleryState): Modifier {
    val line = LocalPlatformColors.current.draftLine
    val paper = MaterialTheme.colorScheme.background
    return drawWithContent {
        val edge = size.height * state.drawn.value
        drawRect(paper)
        clipRect(bottom = edge) { this@drawWithContent.drawContent() }
        if (edge > 0f && edge < size.height) {
            drawLine(line, Offset(0f, edge), Offset(size.width, edge), Size.DRAFT_STROKE.dp.toPx())
        }
    }
}

@Composable
private fun ByYou(modifier: Modifier) = Text(
    "By you",
    modifier.background(LocalPlatformColors.current.ink, CircleShape).padding(horizontal = 10.dp, vertical = 2.dp),
    color = LocalPlatformColors.current.sheet,
    style = MaterialTheme.typography.labelSmall,
    maxLines = 1,
)

/** The space that opens in the middle for an app that isn't there yet. */
@Composable
private fun EmptySpace(words: String, state: GalleryState, spread: Spread) {
    val width = spread.wall.width
    val density = LocalDensity.current
    Box(
        Modifier.zIndex(3f).graphicsLayer {
            translationX = (width - size.width) / 2
            translationY = spread.center - size.height / 2
            alpha = spread.part
            scaleX = 0.86f + 0.14f * spread.part
            scaleY = scaleX
        }.onGloballyPositioned(state::placeSpace)
            .size(with(density) { (width * 0.56f).toDp() }, with(density) { (width * 0.47f).toDp() })
            .draftFrame().background(MaterialTheme.colorScheme.background).padding(Space.L.dp),
        Alignment.Center,
    ) {
        Text(
            words,
            color = LocalPlatformColors.current.draftText,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            maxLines = 5,
        )
    }
}

/** Starts at another place on the screen, such as a small picture that was tapped, and grows from there. */
@Composable
fun Modifier.growFrom(from: Rect?): Modifier {
    if (from == null) return this
    val way = remember { Animatable(0f) }
    var to by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(way) { way.animateTo(1f, Motion.settle()) }
    return onPlaced { to = it.boundsInRoot() }.graphicsLayer {
        val end = to
        if (end == null || end.isEmpty || way.value == 1f) return@graphicsLayer
        val rest = 1 - way.value
        transformOrigin = TransformOrigin(0f, 0f)
        translationX = (from.left - end.left) * rest
        translationY = (from.top - end.top) * rest
        scaleX = 1 + (from.width / end.width - 1) * rest
        scaleY = 1 + (from.height / end.height - 1) * rest
    }
}
