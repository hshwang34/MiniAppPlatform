package dev.miniapp.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MotionMillis
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch

/** What a sample app is about. The words decide which one fits an idea. */
enum class Glyph(
    val one: String,
    val many: String,
    val app: String,
    val todo: String,
    val done: String,
    val items: List<String>,
    val words: String,
    val paint: Int,
    val ground: Int,
    val form: Form,
) {
    PLANT(
        "plant", "plants", "Thirsty Plants", "Needs water", "Watered",
        listOf("Monstera", "Basil", "Fern", "Jade", "Ivy", "Aloe", "Pothos", "Mint", "Calathea"),
        "plant garden flower",
        0, 0, Form.SHELF,
    ),
    PET(
        "pet", "pets", "Hungry Pets", "Hungry", "Fed",
        listOf("Miso", "Pepper", "Olive", "Biscuit", "Juno", "Fig"),
        "pet cat dog feed",
        3, 3, Form.SHELF,
    ),
    PERSON(
        "person", "people", "Whose Turn", "Their turn", "Done",
        listOf(
            "Ana",
            "Ben",
            "Cleo",
            "Dev",
            "Eli",
            "Fay",
            "Gus",
            "Hana",
        ),
        "chore roommate turn friend family people who", 1, 3, Form.WHEEL,
    ),
    MOON(
        "night", "nights", "Moon Tonight", "Clear", "Cloudy",
        listOf("Tonight", "Tomorrow", "Thursday", "Friday"),
        "moon night sleep star dream",
        3, 5, Form.ARC,
    ),
    DROP(
        "glass", "glasses", "Water Today", "To drink", "Drunk",
        listOf(
            "On waking",
            "Breakfast",
            "Morning",
            "Before lunch",
            "Lunch",
            "Afternoon",
            "Dinner",
            "Evening",
        ),
        "drink hydrat glass water", 1, 1, Form.RING,
    ),
    CUP(
        "tea", "teas", "Tea Timer", "Ready", "Later",
        listOf(
            "Green tea",
            "Oolong",
            "Black tea",
            "Mint",
            "Chamomile",
            "Rooibos",
            "White tea",
            "Ginger",
        ),
        "tea brew timer cook", 0, 0, Form.RING,
    ),
    COFFEE(
        "coffee", "coffees", "Coffee Log", "Left today", "Had",
        listOf(
            "First one",
            "Mid-morning",
            "After lunch",
            "With a friend",
            "The late one",
            "Just one more",
        ),
        "coffee espresso", 3, 4, Form.SHELF,
    ),
    BAR(
        "sound", "sounds", "Sound Diary", "New", "Heard",
        listOf(
            "Rain on the stairs",
            "Morning market",
            "Theo laughing",
            "Last tram",
        ),
        "sound music song record voice noise rain", 3, 5, Form.WAVE,
    ),
    SHIRT(
        "outfit", "outfits", "Closet", "Clean", "In the wash",
        listOf(
            "Gray coat",
            "Dark jeans",
            "Red scarf",
            "White shirt",
            "Linen shirt",
            "Blue sweater",
        ),
        "cloth wear outfit laundry", 4, 4, Form.SHELF,
    ),
    DOOR(
        "place", "places", "Side Quest", "To find", "Found",
        listOf(
            "A red door",
            "A cat in a window",
            "Something older than you",
            "A blue bicycle",
            "A clock that is wrong",
        ),
        "quest find walk place trip travel explore visit", 2, 2, Form.ONE,
    ),
    DAY(
        "day", "days", "Good Days", "To do", "Done",
        listOf(
            "Monday",
            "Tuesday",
            "Wednesday",
            "Thursday",
            "Friday",
            "Saturday",
            "Sunday",
        ),
        "day mood habit week year", 0, 4, Form.GRID,
    ),
    BOOK(
        "book", "books", "Lent Out", "Still away", "Back",
        listOf(
            "The gray atlas", "Bread at home", "Short stories", "Old maps", "Garden birds",
            "The blue cookbook", "Knots", "Night trains", "A field guide",
        ),
        "book read lent lend librar",
        1, 1, Form.SHELF,
    ),
    NOTE(
        "song", "songs", "Guitar Days", "To play", "Played",
        listOf(
            "Scales",
            "The slow one",
            "The new one",
            "The one for Ana",
            "Just for fun",
        ),
        "guitar piano violin practi", 3, 5, Form.WAVE,
    ),
    STAR(
        "win", "wins", "Small Wins", "To do", "Done",
        listOf(
            "Called the bank",
            "Fixed the lamp",
            "Wrote a letter",
            "Went to bed early",
            "Cooked for six",
            "Ran in the rain",
        ),
        "proud goal achiev", 2, 2, Form.GRID,
    ),
    ;

    /** Finishes a line such as "3 need water". */
    val left get() = when (this) {
        PLANT -> "need water";
        PERSON -> "up next";
        else -> todo.lowercase()
    }
}

/** How the things are laid out. [how] finishes the sentence "Every sound you keep, ...". */
enum class Form(val noun: String, val how: String, val count: Int) {
    SHELF("Shelf", "side by side on a shelf", 9),
    GRID("Year", "in its own place in the year", 28),
    WHEEL("Wheel", "on a wheel you can spin", 8),
    RING("Clock", "around a clock", 12),
    WAVE("Wave", "as one long wave", 14),
    ARC("Sky", "across the sky", 7),
    ONE("Day", "one at a time", 5),
}

/** How the things that need the person stand out. */
enum class Stand(val title: String) { COLOR("By color"), SIZE("By size"), FIRST("They come first") }

data class Design(
    val glyph: Glyph,
    val form: Form = glyph.form,
    val stand: Stand = Stand.COLOR,
    val paint: Int = glyph.paint,
    val ground: Int = glyph.ground,
    val scale: Float = 1f,
    val inked: Boolean = true,
    /** Colors from a photo, for the things and for the background. */
    val ownPaint: Paint? = null,
    val ownGround: Paint? = null,
    /** What the app does that a drawing can't show. */
    val does: List<String> = emptyList(),
) {
    val colors get() = ownPaint ?: PAINTS[paint]
    fun ground(dark: Boolean) = ownGround?.let { if (dark) it.dark else it.light } ?: groundOf(ground, dark)
    fun painted(index: Int) = copy(paint = index % PAINTS.size, ownPaint = null)
    fun grounded(index: Int) = copy(ground = index, ownGround = null)
}

class Paint(
    val name: String,
    val main: Color,
    val second: Color,
    val accent: Color,
    val light: Color = Color.Unspecified,
    val dark: Color = Color.Unspecified,
)

val PAINTS = listOf(
    Paint("Leaf", Color(0xFF3F8A5B), Color(0xFF9BA79C), Color(0xFFE07A4F)),
    Paint("Lagoon", Color(0xFF1F7A78), Color(0xFF8FB5B0), Color(0xFFF0A24A)),
    Paint("Berry", Color(0xFF9C3D63), Color(0xFFC9A3B2), Color(0xFFF2B84B)),
    Paint("Honey", Color(0xFFD9791F), Color(0xFFC9B08C), Color(0xFF7A4BA0)),
    Paint("Ink", Color(0xFF3B4246), Color(0xFFA3A9AC), Color(0xFFE2543E)),
)
private val GROUNDS =
    listOf(
        0xFFE6EFE4 to 0xFF1B2620,
        0xFFDDECEA to 0xFF172A2A,
        0xFFF7E6EC to 0xFF2B1A22,
        0xFFFBEBCB to 0xFF2E2414,
        0xFFF1EFEA to 0xFF232425,
        0xFF2A1D27 to 0xFF2A1D27,
    )
const val PAPER = 4
const val NIGHT = 5
fun groundOf(index: Int, dark: Boolean) = Color(if (dark) GROUNDS[index].second else GROUNDS[index].first)

private fun path(data: String) = PathParser().parsePathString(data).toPath()
private val POT = path("M16 36H44V41H42L39 55H21L18 41H16Z")
private const val CUP = "M10 20H44V36C44 46 37 50 27 50S10 46 10 36ZM44 24H48C56 24 56 38 43 38V34C50 34 50 28 44 28Z"
private val SHAPES: Map<Glyph, Path> = mapOf(
    Glyph.PLANT to path(
        "M30 26C20 26 16 19 15 12C24 12 30 17 30 26ZM30 21C31 12 37 7 46 7C46 16 40 21 30 21ZM29 20H31V37H29Z",
    ),
    Glyph.PET to path("M12 12L23 20H37L48 12V36C48 46 40 52 30 52C20 52 12 46 12 36Z"),
    Glyph.PERSON to path("M30 6A11 11 0 1 1 29.9 6ZM9 54C9 39 19 32 30 32S51 39 51 54Z"),
    Glyph.DROP to path("M30 6C40 20 47 29 47 38A17 17 0 0 1 13 38C13 29 20 20 30 6Z"),
    Glyph.CUP to path(CUP),
    Glyph.COFFEE to path(CUP),
    Glyph.BAR to path("M22 14A8 8 0 0 1 38 14V46A8 8 0 0 1 22 46Z"),
    Glyph.SHIRT to path("M20 10L30 16L40 10L55 21L48 31L43 28V52H17V28L12 31L5 21Z"),
    Glyph.DOOR to path("M13 54V24Q30 -4 47 24V54Z"),
    Glyph.DAY to path("M16 8H44A8 8 0 0 1 52 16V44A8 8 0 0 1 44 52H16A8 8 0 0 1 8 44V16A8 8 0 0 1 16 8Z"),
    Glyph.BOOK to path("M17 6H45V44H19A3 3 0 0 0 19 50H45V54H18A6 6 0 0 1 12 48V11A5 5 0 0 1 17 6Z"),
    Glyph.NOTE to path("M23 11L49 5V41A8 7 0 1 1 43 34V18L29 21V47A8 7 0 1 1 23 40Z"),
    Glyph.STAR to path("M30 6L37 22L54 24L41 36L45 53L30 44L15 53L19 36L6 24L23 22Z"),
)
private val PHASES = List(7) { i ->
    val disc = Path().apply { addOval(Rect(Offset(30f, 30f), 23f)) }
    if (i == 3) disc else Path().apply {
        op(
            disc,
            Path().apply {
                addOval(Rect(Offset(30f + (if (i < 3) -1 else 1) * (46f - kotlin.math.abs(3 - i) * 12f), 30f), 24f))
            },
            PathOperation.Difference,
        )
    }
}

/** How many things are drawn. A year or a wave is always whole. The others show what the app holds. */
private fun Design.drawn(form: Form) =
    if (form == Form.GRID || form == Form.WAVE || form == Form.ARC) form.count else minOf(form.count, glyph.items.size)

/** 0 for three on a shelf, 1 for five. In between only while the picture changes its height. */
private fun wide(w: Float, h: Float, n: Float) = if (n > 6.5f) ((w / h - 1.95f) / 0.2f).coerceIn(0f, 1f) else 0f

/** Where thing [i] of [n] goes, as x, y and half its size. Things the layout has no room for shrink to nothing. */
private fun place(form: Form, i: Int, n: Float, w: Float, h: Float, spin: Float): Triple<Float, Float, Float> {
    val k = i % ceil(n).toInt()
    val small = minOf(w, h)
    fun around(angle: Float, r: Float, x: Float = w / 2, y: Float = h / 2) =
        Offset(x + cos(angle) * r, y + sin(angle) * r)
    val (at, half) = when (form) {
        Form.GRID -> {
            val s = minOf(w / 7, h / 4)
            Offset(w / 2 + (k % 7 - 3) * s, h / 2 + (k / 7 - 1.5f) * s) to s * 0.44f
        }
        Form.SHELF -> {
            fun on(across: Int): Pair<Offset, Float> {
                val rows = maxOf(n / across, ceil(n / across - 0.01f))
                val s = minOf(w / across, h / rows)
                return Offset(w / across * (k % across + 0.5f), h / 2 + (k / across - (rows - 1) / 2) * s) to s * 0.46f
            }
            val (a, sizeA) = on(3)
            val (b, sizeB) = on(5)
            val t = wide(w, h, n)
            a + (b - a) * t to sizeA + (sizeB - sizeA) * t
        }
        Form.WHEEL -> around((k * 360f / n - 90f) * PI.toFloat() / 180 + spin, small * 0.36f) to small * 0.13f
        Form.RING -> around((k * 360f / n - 90f) * PI.toFloat() / 180, small * 0.41f) to small * 0.085f
        Form.WAVE -> {
            val s = w / n
            Offset(s * (k + 0.5f), h / 2 + sin(k * 0.85f) * h * 0.24f) to minOf(s * 0.68f, h * 0.2f)
        }
        Form.ARC -> {
            val a = (200f + k * 140f / 6) * PI.toFloat() / 180
            Offset(w / 2 + cos(a) * w * 0.44f, h * 0.86f + sin(a) * h * 0.68f) to minOf(w * 0.075f, h * 0.15f)
        }
        Form.ONE -> if (k == 0) Offset(w / 2, h * 0.4f) to small * 0.36f else Offset(
            w / 2 + (k - 2.5f) * small * 0.2f,
            h * 0.91f,
        ) to small * 0.075f
    }
    return Triple(at.x, at.y, half * (n - i).coerceIn(0f, 1f))
}

private const val CELLS = 28
private val MARKS = listOf(1, 2, 7)
private val SPIN = CubicBezierEasing(0.1f, 0.7f, 0.1f, 1f)

/**
 * A sample app's picture. Any thing can take any layout, and a change of either moves from one to the other.
 *
 * @param marks the things that need the person, or null for a sample.
 * @param play true if touching it does something, without keeping it.
 * @param drawOn true to draw the lines when it first appears.
 * @param onTouch gets the thing that was touched, or null for the background, and the place from 0 to 1.
 */
@Composable
fun DesignArt(
    design: Design,
    modifier: Modifier = Modifier,
    marks: List<Int>? = null,
    play: Boolean = false,
    drawOn: Boolean = false,
    pad: Dp = 14.dp,
    onTouch: ((Int?, Float, Float) -> Unit)? = null,
) {
    val dark = isSystemInDarkTheme()
    val slow = tween<Float>(MotionMillis.INK_IN)
    val paint = design.colors
    val ground by animateColorAsState(design.ground(dark), tween(MotionMillis.INK_IN), label = "ground")
    val lift = if (design.ground(dark).luminance() < 0.2f) 0.3f else 0f
    val main by animateColorAsState(lerp(paint.main, Color.White, lift), tween(MotionMillis.INK_IN), label = "main")
    val second by animateColorAsState(paint.second, tween(MotionMillis.INK_IN), label = "second")
    val accent by animateColorAsState(
        lerp(paint.accent, Color.White, lift / 2),
        tween(MotionMillis.INK_IN),
        label = "accent",
    )
    val forms = Form.entries.map { animateFloatAsState(if (it == design.form) 1f else 0f, slow, label = "form") }
    val glyphs = Glyph.entries.map { animateFloatAsState(if (it == design.glyph) 1f else 0f, slow, label = "glyph") }
    val stands = Stand.entries.map { animateFloatAsState(if (it == design.stand) 1f else 0f, slow, label = "stand") }
    val scale by animateFloatAsState(design.scale, slow, label = "scale")
    val ink by animateFloatAsState(if (design.inked) 1f else 0f, tween(MotionMillis.INK_IN * 2), label = "ink")
    val lines = remember { Animatable(if (drawOn) 0f else 1f) }
    LaunchedEffect(lines) { lines.animateTo(1f, tween(1100)) }
    val blue = LocalPlatformColors.current.draftLine
    val spin = remember { Animatable(0f) }
    val own = remember(design.glyph) { mutableStateListOf<Int>().apply { addAll(marks ?: MARKS) } }
    val marked = if (play) own else marks ?: MARKS
    val counts = Form.entries.map { animateFloatAsState(design.drawn(it).toFloat(), slow, label = "count") }
    val scope = rememberCoroutineScope()
    val shape by rememberUpdatedState(design)
    val touched by rememberUpdatedState(onTouch)
    val touch = if (!play && onTouch == null) Modifier else Modifier.pointerInput(play) {
        detectTapGestures { at ->
            val edge = pad.toPx()
            val i = (0 until shape.drawn(shape.form)).firstOrNull { i ->
                val (x, y, half) = place(
                    shape.form,
                    i,
                    shape.drawn(shape.form).toFloat(),
                    size.width - 2 * edge,
                    size.height - 2 * edge,
                    spin.value,
                )
                (at - Offset(x + edge, y + edge)).getDistance() < maxOf(half * shape.scale * 1.2f, 22.dp.toPx())
            }
            touched?.invoke(i, at.x / size.width, at.y / size.height)
            if (play && shape.form == Form.WHEEL) scope.launch {
                own.clear()
                val people = shape.drawn(Form.WHEEL)
                val turn = 2 * PI.toFloat() / people
                spin.animateTo(
                    (spin.value / turn).roundToInt() * turn +
                        turn * (3 * people + (at.x.toInt() * 7 + at.y.toInt()) % people),
                    tween(2200, easing = SPIN),
                )
                own.add(((-(spin.value / turn).roundToInt()) % people + people) % people)
            } else if (play && i != null) { if (i in own) own.remove(i) else own.add(i) }
        }
    }
    Box(
        modifier.fillMaxSize().background(ground).then(touch).semantics {
            contentDescription = "${design.glyph.many.replaceFirstChar { it.uppercase() }}, ${design.form.how}"
        },
    ) {
        // Marked things grow a little when they change.
        val pops =
            List(CELLS) { i ->
                animateFloatAsState(if (i in marked) 1f else 0f, tween(MotionMillis.MOVE), label = "mark")
            }
        Canvas(Modifier.fillMaxSize().padding(pad)) {
            val order = marked + (0 until CELLS).filter { it !in marked }
            val shelf = forms[Form.SHELF.ordinal].value
            if (shelf > 0f && ink > 0f) {
                val n = counts[Form.SHELF.ordinal].value
                val t = wide(size.width, size.height, n)
                for ((across, there) in listOf(3 to 1 - t, 5 to t)) {
                    val rows = ceil(n / across - 0.01f).toInt()
                    val s = minOf(size.width / across, size.height / rows)
                    if (there > 0f) for (r in 0 until rows) {
                        val y = size.height / 2 + (r - (rows - 1) / 2f) * s + s * 0.41f
                        drawLine(
                            second,
                            Offset(size.width / 2 * (1 - shelf), y),
                            Offset(size.width / 2 * (1 + shelf), y),
                            1.5.dp.toPx(),
                            StrokeCap.Round,
                            alpha = 0.6f * ink * there,
                        )
                    }
                }
            }
            val wheel = forms[Form.WHEEL.ordinal].value
            if (wheel > 0f) {
                val tip = size.height / 2 - size.minDimension * 0.2f
                drawPath(
                    Path().apply {
                        moveTo(size.width / 2, tip)
                        lineTo(size.width / 2 - 8.dp.toPx(), tip + 13.dp.toPx())
                        lineTo(size.width / 2 + 8.dp.toPx(), tip + 13.dp.toPx())
                        close()
                    },
                    lerp(blue, main, ink),
                    alpha = wheel,
                )
            }
            for (i in 0 until CELLS) {
                val rank = order.indexOf(i)
                val front = stands[Stand.FIRST.ordinal].value
                var x = 0f
                var y = 0f
                var half = 0f
                for (form in Form.entries) {
                    val part = forms[form.ordinal].value
                    if (part <= 0f) continue
                    val a = place(form, i, counts[form.ordinal].value, size.width, size.height, spin.value)
                    val b = place(form, rank, counts[form.ordinal].value, size.width, size.height, spin.value)
                    x += part * (a.first + (b.first - a.first) * front)
                    y += part * (a.second + (b.second - a.second) * front)
                    half += part * (a.third + (b.third - a.third) * front)
                }
                val mark = pops[i].value
                val sized = stands[Stand.SIZE.ordinal].value
                half *= scale * (1 + 0.12f * mark) * (1 + sized * (if (mark > 0.5f) 0.1f else -0.35f))
                if (half < 0.5f) continue
                val color = lerp(main, accent, mark * (1 - sized * 0.6f))
                val filled = (ink * 1.7f - i % 9 * 0.08f).coerceIn(0f, 1f)
                for (glyph in Glyph.entries) {
                    val part = glyphs[glyph.ordinal].value
                    if (part > 0.02f) thing(
                        glyph, i, Offset(x, y), half * part, color, second, ground, blue, filled,
                        (lines.value * 1.5f - i % 9 * 0.06f).coerceIn(
                            0f,
                            1f,
                        ),
                        1 - front * 0.5f * (1 - mark),
                    )
                }
            }
        }
    }
}

private fun DrawScope.thing(
    glyph: Glyph,
    i: Int,
    at: Offset,
    half: Float,
    color: Color,
    second: Color,
    ground: Color,
    blue: Color,
    filled: Float,
    drawn: Float,
    alpha: Float,
) {
    val unit = half / 30
    // Sounds differ in height, so that they look like sounds.
    val tall = if (glyph == Glyph.BAR) listOf(0.55f, 0.9f, 1.15f, 0.7f, 1f, 0.45f, 0.8f)[i % 7] else 1f
    translate(at.x - half, at.y - half * tall) {
        scale(unit, unit * tall, Offset.Zero) {
            val shape = if (glyph == Glyph.MOON) PHASES[i % 7] else SHAPES.getValue(glyph)
            if (filled > 0f) {
                if (glyph == Glyph.PLANT) drawPath(POT, second, alpha = alpha * filled)
                if (glyph == Glyph.MOON) drawCircle(color, 23f, Offset(30f, 30f), alpha = 0.22f * filled)
                drawPath(shape, color, alpha = alpha * filled)
                if (glyph == Glyph.PET) for (x in listOf(23f, 37f)) drawCircle(
                    ground,
                    3f,
                    Offset(x, 33f),
                    alpha = filled,
                )
                if (glyph == Glyph.DOOR) drawCircle(ground, 2.6f, Offset(40f, 36f), alpha = filled)
            }
            if (filled < 1f) {
                val line =
                    Stroke(
                        minOf(1.5.dp.toPx(), half / 9) / unit,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(220f * drawn + 0.01f, 220f)),
                    )
                if (glyph == Glyph.PLANT) drawPath(POT, blue, 1 - filled, line)
                drawPath(shape, blue, 1 - filled, line)
            }
        }
    }
}
