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
    pieces: List<Piece>, state: GalleryState, focus: String?, parting: String?, drafts: Set<String>, covered: Int,
    onOpen: (String) -> Unit, modifier: Modifier = Modifier, art: @Composable (String, Boolean) -> Unit,
) = BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
    val density = LocalDensity.current
    val width = constraints.maxWidth.toFloat()
    val wall = remember(pieces, width) { state.build(pieces, width, with(density) { Space.S.dp.toPx() }) as Wall }
    val center = (constraints.maxHeight - covered) / 2f
    state.center = center
    val apart = focus != null || parting != null
    val moving = !apart && !state.held && mayMove()
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val speed = with(density) { 20.dp.toPx() } / 1000
        var last = -1L
        while (true) withInfiniteAnimationFrameMillis { now -> if (last >= 0) state.offset -= (now - last).coerceAtMost(48) * speed; last = now }
    }
    // Both stay until the wall has closed again.
    var forward by remember { mutableStateOf(focus) }
    var words by remember { mutableStateOf(parting) }
    // A spring, so that another tap on the way turns it around from where it is.
    val part by animateFloatAsState(if (apart) 1f else 0f, Motion.settle(), label = "apart") { if (it == 0f) { forward = null; words = null } }
    if (focus != null) { forward = focus; words = null }
    if (parting != null) { words = parting; forward = null }

    val scope = rememberCoroutineScope()
    val open by rememberUpdatedState(onOpen)
    val drag = rememberDraggableState { state.offset += it }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                state.held = true
                try { do { val event = awaitPointerEvent() } while (event.changes.any { it.pressed }) } finally { state.held = false }
            }
        }.draggable(
            drag, Orientation.Vertical, enabled = !apart,
            onDragStopped = { speed ->
                scope.launch { var last = 0f; AnimationState(0f, speed).animateDecay(exponentialDecay(1.6f)) { if (state.held) cancelAnimation() else { state.offset += value - last; last = value } } }
            },
        ),
    ) {
        pieces.forEachIndexed { i, piece ->
            key(piece.id) {
                val front = piece.id == forward
                val made = piece.id == state.making
                val draft = made || piece.id in drafts || piece.id in state.drafts && (!front || state.ideas != null)
                val corner by animateDpAsState(if (draft) 0.dp else 18.dp, Motion.inkIn(), label = "corner")
                val shape = RoundedCornerShape(corner)
                Box(
                    Modifier.zIndex(if (front) 2f else if (piece.mine) 1f else 0f)
                        .graphicsLayer {
                            val at = wall.at(i, state.offset)
                            transformOrigin = TransformOrigin.Center
                            if (front) {
                                translationX = at.x + ((width - wall.column) / 2 - at.x) * part
                                translationY = at.y + (center - wall.heights[i] / 2 - at.y) * part
                                scaleX = 1 + (FOCUS_SCALE - 1) * part; scaleY = scaleX
                            } else {
                                val from = at.y + wall.heights[i] / 2 - center
                                translationX = at.x + (i % COLUMNS - 1) * wall.column * 0.46f * part
                                translationY = at.y + (if (from < 0) -1 else 1) * (if (i % COLUMNS == 1) wall.column * 1.4f else 14.dp.toPx()) * part
                                alpha = 1 - 0.68f * part
                            }
                        }
                        .onGloballyPositioned { state.place(piece.id, it) }
                        .size(with(density) { wall.column.toDp() }, with(density) { wall.heights[i].toDp() }),
                ) {
                    Box(
                        Modifier.fillMaxSize().clip(shape)
                            .then(if (draft) Modifier.border(Size.DRAFT_STROKE.dp, LocalPlatformColors.current.draftLine, shape) else Modifier)
                            .clickable(enabled = !apart || front && !piece.mine, onClickLabel = if (state.ideas?.contains(piece.id) == true) "See the idea" else "Try it", role = Role.Button) { open(piece.id) }
                            .semantics { contentDescription = "${piece.name}, ${if (state.ideas?.contains(piece.id) == true) "an idea" else piece.maker?.let { "by $it" } ?: "ready to try"}." + if (piece.words.isEmpty()) "" else " “${piece.words}”" },
                    ) {
                        val colors = LocalPlatformColors.current
                        val paper = MaterialTheme.colorScheme.background
                        // While it is made, the picture is drawn from the top down, behind a pencil line.
                        val sketch = if (!made) Modifier else Modifier.drawWithContent {
                            val edge = size.height * state.drawn.value
                            drawRect(paper)
                            clipRect(bottom = edge) { this@drawWithContent.drawContent() }
                            if (edge > 0f && edge < size.height) drawLine(colors.draftLine, Offset(0f, edge), Offset(size.width, edge), Size.DRAFT_STROKE.dp.toPx())
                        }
                        Box(Modifier.fillMaxSize().clearAndSetSemantics { }.then(sketch)) { art(piece.id, !draft) }
                        if (made) Text(
                            piece.words.take(state.written), Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = 1 - state.drawn.value }.padding(10.dp),
                            color = colors.draftText, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    if (piece.mine) Text(
                        "By you", Modifier.align(Alignment.BottomCenter).offset(y = 11.dp).background(LocalPlatformColors.current.ink, CircleShape).padding(horizontal = 10.dp, vertical = 2.dp),
                        color = LocalPlatformColors.current.sheet, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    )
                }
            }
        }
        words?.let {
            Box(
                Modifier.zIndex(3f).graphicsLayer {
                    translationX = (width - size.width) / 2; translationY = center - size.height / 2
                    alpha = part; scaleX = 0.86f + 0.14f * part; scaleY = scaleX
                }.onGloballyPositioned(state::placeSpace).size(with(density) { (width * 0.56f).toDp() }, with(density) { (width * 0.47f).toDp() })
                    .draftFrame().background(MaterialTheme.colorScheme.background).padding(Space.L.dp),
                Alignment.Center,
            ) { Text(it, color = LocalPlatformColors.current.draftText, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 5) }
        }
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
        translationX = (from.left - end.left) * rest; translationY = (from.top - end.top) * rest
        scaleX = 1 + (from.width / end.width - 1) * rest; scaleY = 1 + (from.height / end.height - 1) * rest
    }
}
