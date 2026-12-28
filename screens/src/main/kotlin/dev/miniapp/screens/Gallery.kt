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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.layout.LayoutCoordinates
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
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One app in the moving gallery.
 *
 * @param maker null if nobody has made it, or if it says nothing about its maker.
 * @param words the sentence it was made from, or empty if it isn't known.
 * @param tall its height for a width of 1.
 */
data class Piece(val id: String, val name: String, val maker: String?, val words: String, val tall: Float, val mine: Boolean = false)

private const val COLUMNS = 3
/** The columns move at different speeds, so that the wall feels loose. */
private val SPEEDS = listOf(0.8f, 1.15f, 0.95f)
/** How much bigger the app in the middle is. */
private const val FOCUS_SCALE = 1.5f

/** Where everything on the wall is. All in pixels. */
private class Wall(val pieces: List<Piece>, val width: Float, gap: Float) {
    val column = (width - gap * (COLUMNS - 1)) / COLUMNS
    val heights = pieces.map { it.tall * column }
    private val step = column + gap
    private val total = FloatArray(COLUMNS)
    private val start = FloatArray(pieces.size).also { for (i in pieces.indices) { it[i] = total[i % COLUMNS]; total[i % COLUMNS] += heights[i] + gap } }
    private val lead = heights.max()

    /** The top left corner. An app that leaves at one end comes back at the other, out of sight. */
    fun at(i: Int, offset: Float): Offset { val c = i % COLUMNS; return Offset(c * step, (start[i] + offset * SPEEDS[c]).mod(total[c]) - lead) }
    fun middle(i: Int, offset: Float) = at(i, offset).y + heights[i] / 2
}

/**
 * Where the gallery is and which apps are still drawings. It lasts while other screens are open, so the gallery goes on
 * where it was.
 *
 * @param ideas pieces that nobody has made. They stay drawings, and no other piece becomes one. Null to draw all of
 * them again and again.
 */
@Stable
class GalleryState(internal val ideas: Set<String>? = null) {
    internal var offset by mutableFloatStateOf(0f)
    internal var held by mutableStateOf(false)
    internal val drafts = mutableStateListOf<String>()
    internal var center = 0f
    /** The app that is made in front of the person: its sentence is written on it, then its picture is drawn. */
    internal var making by mutableStateOf<String?>(null)
    internal var written by mutableIntStateOf(0)
    /** How much of that picture is drawn. */
    internal val drawn = Animatable(1f)
    /** How many were made that way. After a few, the wall rests. */
    internal var made = 0
    /** The sentence that was told last. It is there again when the person comes back. */
    internal var last: Piece? = null
    /** The apps that were told about last. They wait before their turn comes again. */
    private val told = ArrayDeque<String>()
    private var wall: Wall? = null
    private val placed = mutableMapOf<String, LayoutCoordinates>()
    private var space: LayoutCoordinates? = null

    internal fun build(pieces: List<Piece>, width: Float, gap: Float): Any {
        if (wall == null) drafts += ideas ?: pieces.filterIndexed { i, _ -> i % 5 == 1 || i % 4 == 2 }.map { it.id }
        return Wall(pieces, width, gap).also { wall = it }
    }
    internal fun place(id: String, at: LayoutCoordinates) { placed[id] = at }
    internal fun placeSpace(at: LayoutCoordinates) { space = at }

    /** Where an app is on the screen now, so that it can grow from there. */
    fun boundsOf(id: String): Rect? = placed[id]?.takeIf { it.isAttached }?.boundsInRoot()
    /** Where the empty space is on the screen now. */
    fun spaceBounds(): Rect? = space?.takeIf { it.isAttached }?.boundsInRoot()

    /** The place in the middle column that is closest to the center. */
    fun closest(): Int = wall?.let { w -> w.pieces.indices.filter { it % COLUMNS == 1 }.minBy { abs(w.middle(it, offset) - center) } } ?: 1

    /**
     * The next app to tell about. It is in full view. Where the gallery draws apps itself, it is one that still is a
     * drawing if there is one. Where some are ideas for good, a real app comes first, because only that one can be
     * shown to end in ink.
     */
    internal fun next(): Piece? {
        val w = wall ?: return null
        val seen = w.pieces.indices.filter { !w.pieces[it].mine && w.pieces[it].words.isNotEmpty() && w.pieces[it].id !in told && w.at(it, offset).y > 0 && w.middle(it, offset) + w.heights[it] / 2 < center * 2 }
            .sortedBy { abs(w.middle(it, offset) - center) }.map { w.pieces[it] }
        return (seen.firstOrNull { (it.id in drafts) == (ideas == null) } ?: seen.firstOrNull())?.also { told += it.id; if (told.size > 7) told.removeFirst() }
    }
    /** Apps that are out of sight can be drawn again. */
    internal fun renew() {
        val w = wall?.takeIf { ideas == null } ?: return
        for (i in w.pieces.indices) if (i % 2 == 0 && !w.pieces[i].mine && w.middle(i, offset).let { it < -w.heights[i] || it > center * 2 + w.heights[i] } && w.pieces[i].id !in drafts) drafts += w.pieces[i].id
    }
}

/** False if the person turned animations off, or finds things by touch. */
@Composable
private fun mayMove(): Boolean {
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

/** How many apps are made in front of the person before the wall rests. */
private const val MADE_AT_FIRST = 3

/**
 * Shows that an app starts as a sentence. A few times, a sentence is written here and on its app, and then the app's
 * picture is drawn. After that the last sentence stays and nothing more moves.
 */
@Composable
internal fun Sentences(state: GalleryState, modifier: Modifier = Modifier) {
    var piece by remember { mutableStateOf(state.last) }
    var letters by remember { mutableIntStateOf(state.last?.words?.length ?: 0) }
    var done by remember { mutableStateOf(state.last?.let { it.id !in state.drafts } ?: false) }
    val moves = mayMove()
    LaunchedEffect(moves) {
        delay(500)
        while (state.made < MADE_AT_FIRST) {
            val next = state.next()
            if (next == null) { delay(500); continue }
            try {
                if (state.ideas == null && next.id !in state.drafts) state.drafts += next.id
                done = false; letters = 0; piece = next; state.last = next
                if (moves) {
                    state.written = 0; state.drawn.snapTo(0f); state.making = next.id
                    while (letters < next.words.length) { letters += 2; state.written = letters; delay(36) }
                    delay(MotionMillis.INK_IN.toLong())
                    state.drawn.animateTo(1f, Motion.inkIn())
                } else letters = next.words.length
                delay(200)
            } finally {
                // Also when the person goes on in the middle of it.
                state.making = null
                if (state.ideas == null) state.drafts -= next.id
            }
            // The words of an idea stay blue, like its drawing.
            done = next.id !in state.drafts
            state.made++
            // Without motion one sentence is enough. It stays.
            if (!moves) return@LaunchedEffect
            delay(1900)
            state.renew()
        }
    }
    val colors = LocalPlatformColors.current
    // Each app says its own sentence to a screen reader.
    Text(
        piece?.let { "“${it.words.take(letters)}" + if (letters >= it.words.length) "”" else "" }.orEmpty(), modifier.clearAndSetSemantics { },
        color = if (done) colors.ink else colors.draftText, style = MaterialTheme.typography.titleMedium, minLines = 2,
    )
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
