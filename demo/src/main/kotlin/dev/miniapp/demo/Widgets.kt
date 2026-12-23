package dev.miniapp.demo

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Support

private val MOOD_COLORS = listOf(0xFFF0B02E, 0xFF79B56A, 0xFFC9B08C, 0xFF9790CF, 0xFFE07A68).map { Color(it) }

/** One filled shape of a drawing, on a square of 100. */
private class Shape(path: String, val color: Color) { val path = PathParser().parsePathString(path).toPath() }

private val GARMENTS = listOf(
    listOf(
        Shape("M37 14 L50 21 L63 14 L78 22 L88 62 L78 65 L73 44 L74 108 L26 108 L27 44 L22 65 L12 62 L22 22Z", Color(0xFF59636E)),
        Shape("M50 21 L41 15 L38 34 L50 58 L62 34 L59 15Z", Color(0xFF434C56)),
    ),
    listOf(Shape("M30 12H70L76 108H57L50 40L43 108H24Z", Color(0xFFB99B78)), Shape("M30 12H70L70.6 20H29.4Z", Color(0xFF9C8161))),
    listOf(
        Shape("M14 50 Q16 38 28 40 L42 56 Q60 60 66 70 V78 H14Z", Color(0xFF33302E)), Shape("M12 78H68V84H12Z", Color(0xFFD9D2C8)),
        Shape("M34 76 Q36 62 48 64 L62 80 Q80 84 86 94 V100 H34Z", Color(0xFF4A4643)), Shape("M32 100H88V106H32Z", Color(0xFFD9D2C8)),
    ),
)
private val LEAVES = PathParser().parsePathString("M30 26C20 26 16 19 15 12C24 12 30 17 30 26ZM30 21C31 12 37 7 46 7C46 16 40 21 30 21Z").toPath()
private val POT = PathParser().parsePathString("M16 36H44V41H42L39 55H21L18 41H16Z").toPath()
private val STEM = PathParser().parsePathString("M30 36V16").toPath()

/** Each app's picture of what it knows now, in the app's own colors. In the real product, the app itself draws this. */
@Composable
fun Widget(demo: Demo, id: String, wide: Boolean) {
    val dark = isSystemInDarkTheme()
    val ground = when (id.base()) {
        LIFE -> if (dark) Color(0xFF1D171D) else Color(0xFFFBF8F6)
        "closet" -> Color(0xFFF3EFE8)
        "sound" -> Color(0xFF2A1D27)
        "quest" -> Color(0xFF1E5B45)
        "days" -> Color(0xFFF2C14E)
        "tea" -> if (dark) Color(0xFF1F2A20) else Color(0xFFDFE8D5)
        else -> if (dark) Color(0xFF1B2620) else Color(0xFFE6EFE4)
    }
    Box(Modifier.fillMaxSize().background(ground).padding(if (wide) 16.dp else 12.dp)) {
        when (id.base()) {
            LIFE -> if (wide) Year(demo.today, Modifier.fillMaxSize()) else Month(demo.today, Modifier.fillMaxSize())
            PLANTS -> Shelf(demo.dry, Modifier.fillMaxSize())
            "days" -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
                Fixed("12", 76.dp, Color(0xFF241A00))
                Fixed("days", 16.dp, Color(0xFF241A00), Modifier.padding(start = 6.dp, bottom = 12.dp))
            }
            "closet" -> Row(Modifier.fillMaxSize(), Arrangement.Center) { for (garment in GARMENTS) Drawing(garment, Modifier.weight(1f, fill = false).fillMaxHeight().aspectRatio(0.72f)) }
            "sound" -> Wave(Modifier.fillMaxSize())
            "tea" -> Dial(Modifier.fillMaxSize(), if (dark) Color(0xFFE4EFD9) else Color(0xFF26351F))
            else -> Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Door(Modifier.weight(1f).fillMaxHeight())
                Fixed("Find a\nred door", if (wide) 24.dp else 16.dp, Color(0xFFF6E27A), Modifier.weight(1.2f))
            }
        }
    }
}

/** Letters that belong to a picture. They keep their size, because the picture must fit. The words are below it. */
@Composable
private fun Fixed(text: String, size: Dp, color: Color, modifier: Modifier = Modifier) = with(LocalDensity.current) {
    Text(
        text, modifier, color,
        style = MaterialTheme.typography.titleLarge.copy(fontSize = size.toSp(), lineHeight = (size * 1.15f).toSp(), letterSpacing = (-0.02).em),
    )
}

@Composable
private fun Drawing(shapes: List<Shape>, modifier: Modifier) = Canvas(modifier) {
    val scale = minOf(size.width / 100, size.height / 116)
    translate((size.width - 100 * scale) / 2, (size.height - 116 * scale) / 2) {
        scale(scale, scale, Offset.Zero) { for (shape in shapes) drawPath(shape.path, shape.color) }
    }
}

@Composable
private fun Door(modifier: Modifier) = Canvas(modifier) {
    val unit = minOf(size.width / 44, size.height / 54)
    translate((size.width - 44 * unit) / 2, (size.height - 54 * unit) / 2) {
        scale(unit, unit, Offset.Zero) {
            val door = Path().apply { moveTo(9f, 52f); lineTo(9f, 17f); quadraticTo(22f, -6f, 35f, 17f); lineTo(35f, 52f); close() }
            drawPath(door, Color(0xFFE2543E))
            drawPath(door, Color(0xFFF6E27A), style = Stroke(1.6f))
            drawCircle(Color(0xFFF6E27A), 1.8f, Offset(30f, 34f))
            drawLine(Color(0xFFF6E27A), Offset(0f, 53f), Offset(44f, 53f), 1.8f)
        }
    }
}

@Composable
private fun unset() = if (isSystemInDarkTheme()) Color(0xFF4A404B) else Color(0xFFD9CFCC)

@Composable
private fun later() = if (isSystemInDarkTheme()) Color(0xFF2C242D) else Color(0xFFECE5E2)

private fun DrawScope.day(color: Color, x: Float, y: Float, w: Float, h: Float) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(minOf(w, h) * 0.28f))

@Composable
fun Year(today: Int?, modifier: Modifier = Modifier) {
    val unset = unset()
    val later = later()
    val ink = LocalPlatformColors.current.ink
    val now by animateColorAsState(today?.let { MOOD_COLORS[it] } ?: unset, tween(MotionMillis.INK_IN), label = "today")
    Canvas(modifier.semantics { contentDescription = "Your year, one square a day" }) {
        val across = size.width / 53
        val down = size.height / 7
        for (day in 0 until 365) {
            // 1 January 2026 is a Thursday, and a week starts on Monday.
            val x = (day + 3) / 7 * across
            val y = (day + 3) % 7 * down
            val color = if (day < YEAR.size) MOOD_COLORS[YEAR[day]] else if (day == YEAR.size) now else later
            day(color, x + across * 0.09f, y + down * 0.06f, across * 0.82f, down * 0.88f)
            if (day == YEAR.size) drawRoundRect(
                ink, Offset(x - across * 0.12f, y - down * 0.06f), Size(across * 1.24f, down * 1.12f), CornerRadius(across * 0.4f), style = Stroke(1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun Month(today: Int?, modifier: Modifier = Modifier) {
    val unset = unset()
    val later = later()
    val ink = LocalPlatformColors.current.ink
    Canvas(modifier.semantics { contentDescription = "December, one square a day" }) {
        val step = minOf(size.width / 7, size.height / 5)
        val left = (size.width - step * 7) / 2
        for (day in 0 until 31) {
            val x = left + (day + 1) % 7 * step
            val y = (day + 1) / 7 * step
            val color = if (day < 21) MOOD_COLORS[YEAR[334 + day]] else if (day == 21) today?.let { MOOD_COLORS[it] } ?: unset else later
            day(color, x + step * 0.08f, y + step * 0.08f, step * 0.84f, step * 0.84f)
            if (day == 21) drawRoundRect(ink, Offset(x, y), Size(step, step), CornerRadius(step * 0.3f), style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
private fun Wave(modifier: Modifier = Modifier) = Canvas(modifier.semantics { contentDescription = "Rain on the stairs, 42 seconds" }) {
    val bars = listOf(4, 9, 14, 8, 20, 30, 24, 38, 44, 32, 40, 26, 34, 46, 30, 20, 28, 16, 22, 12, 7, 10)
    val step = size.width / bars.size
    bars.forEachIndexed { i, bar ->
        val half = size.height * bar / 100f
        val x = step * (i + 0.5f)
        drawLine(Color(if (i < 9) 0xFFFFB59E else 0xFF6E5A66), Offset(x, size.height / 2 - half), Offset(x, size.height / 2 + half), step * 0.42f, StrokeCap.Round)
    }
}

@Composable
private fun Dial(modifier: Modifier, ink: Color) = Box(modifier, Alignment.Center) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Three minutes" }) {
        val stroke = 8.dp.toPx()
        val side = size.minDimension - stroke
        val from = Offset((size.width - side) / 2, (size.height - side) / 2)
        drawArc(ink.copy(alpha = 0.18f), 0f, 360f, false, from, Size(side, side), style = Stroke(stroke))
        drawArc(ink, -90f, 215f, false, from, Size(side, side), style = Stroke(stroke, cap = StrokeCap.Round))
    }
    Fixed("3:00", 24.dp, ink)
}

/** A plant on a square of 60. With [line] it is a drawing that is not settled yet. */
private fun DrawScope.plant(at: Offset, side: Float, leaves: Color, pot: Color, line: Color? = null) = translate(at.x, at.y) {
    scale(side / 60, side / 60, Offset.Zero) {
        if (line == null) { drawPath(LEAVES, leaves); drawPath(POT, pot); drawPath(STEM, leaves, style = Stroke(2f)) }
        else for (part in listOf(LEAVES, POT, STEM)) drawPath(part, line, style = Stroke(1.6f))
    }
}

@Composable
private fun Shelf(dry: List<Int>, modifier: Modifier = Modifier) = Plants(modifier.semantics { contentDescription = "${dry.size} of 9 plants need water" }) { i, at, side ->
    val thirsty = i in dry
    plant(at, side, Color(if (thirsty) 0xFFD9A441 else 0xFF3F8A5B), Color(if (thirsty) 0xFFE07A4F else 0xFF9BA79C))
}

@Composable
private fun Plants(modifier: Modifier, draw: DrawScope.(Int, Offset, Float) -> Unit) = Canvas(modifier) {
    val columns = if (size.width > size.height * 1.9f) 5 else 3
    val rows = (9 + columns - 1) / columns
    val side = minOf(size.width / columns, size.height / rows)
    for (i in 0 until 9) {
        val across = size.width / columns
        draw(i, Offset(i % columns * across + (across - side) / 2, i / columns * side + (size.height - side * rows) / 2), side)
    }
}

/** The app while it is being made. Each part turns from blue pencil to its own color as a check passes. */
@Composable
fun PlantsInTheMaking(progress: Float) {
    val blue = LocalPlatformColors.current.draftLine
    val shown by animateFloatAsState(progress * 9, tween(MotionMillis.INK_IN * 2), label = "made")
    Plants(Modifier.fillMaxSize().padding(12.dp).semantics { contentDescription = "Your app, partly made" }) { i, at, side ->
        plant(at, side, Color(0xFF3F8A5B), Color(0xFF9BA79C), if (i < shown.toInt()) null else blue)
    }
}

/** Another app while it is being made. Its picture is filled in behind a blue line. */
@Composable
fun InTheMaking(demo: Demo, id: String, progress: Float) {
    val blue = LocalPlatformColors.current.draftLine
    val shown by animateFloatAsState(progress, tween(MotionMillis.INK_IN * 2), label = "made")
    Box(Modifier.fillMaxSize().drawWithContent {
        val edge = size.width * shown
        clipRect(right = edge) { this@drawWithContent.drawContent() }
        drawLine(blue, Offset(edge, 0f), Offset(edge, size.height), 1.5.dp.toPx())
    }) { Widget(demo, id, wide = false) }
}

/** Rough versions of the three layouts. They are blue, because nothing is settled yet. */
@Composable
fun LayoutArt(index: Int) {
    val colors = LocalPlatformColors.current
    val sketch: @Composable (Modifier) -> Unit = { size -> Canvas(size) {
        val side = this.size.minDimension
        plant(Offset((this.size.width - side) / 2, (this.size.height - side) / 2), side, Color.Unspecified, Color.Unspecified, colors.draftLine)
    } }
    Column(Modifier.fillMaxSize().padding(20.dp).clearAndSetSemantics { }, Arrangement.spacedBy(12.dp)) {
        when (index) {
            0 -> repeat(3) { Row(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) { repeat(3) { sketch(Modifier.weight(1f).fillMaxHeight()) } } }
            1 -> {
                sketch(Modifier.weight(1f).fillMaxWidth())
                Text("Basil", color = colors.draftText, style = MaterialTheme.typography.headlineLarge)
                Text("Needs water today", color = colors.draftText)
            }
            else -> listOf("Mon", "Tue", "Wed", "Thu", "Fri").forEachIndexed { i, day ->
                Row(Modifier.weight(1f), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Text(day, Modifier.weight(1f), color = colors.draftText, style = MaterialTheme.typography.bodySmall)
                    repeat(listOf(3, 1, 2, 0, 1)[i]) { sketch(Modifier.size(44.dp)) }
                }
            }
        }
    }
}

/** What opens when a tile is tapped. */
@Composable
fun SampleApp(demo: Demo, id: String, sample: Boolean) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
    if (sample) Support("You're trying it with sample days. Nothing is kept.")
    Surface(Modifier.fillMaxWidth().height(if (id.base() == LIFE) 150.dp else 220.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Widget(demo, id, wide = true)
    }
    when (id.base()) {
        LIFE -> {
            Heading("How was today?", Modifier.padding(top = 8.dp), MaterialTheme.typography.headlineLarge)
            MOODS.forEachIndexed { i, mood ->
                val on = demo.today == i
                Surface(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).selectable(on, role = Role.RadioButton) { demo.setMood(i) },
                    shape = MaterialTheme.shapes.large,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(32.dp).background(MOOD_COLORS[i], RoundedCornerShape(9.dp)))
                        Text(mood, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        PLANTS -> PLANT_NAMES.forEachIndexed { i, plant ->
            val thirsty = i in demo.dry
            Row(
                Modifier.fillMaxWidth().toggleable(!thirsty, role = Role.Checkbox) { demo.water(i) }.heightIn(min = 60.dp),
                Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
            ) {
                Box(Modifier.size(14.dp).background(Color(if (thirsty) 0xFFE07A4F else 0xFF3F8A5B), CircleShape))
                Text(plant, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(if (thirsty) "Needs water" else "Watered", style = MaterialTheme.typography.bodySmall)
            }
        }
        else -> for ((name, detail) in ROWS.getValue(id.base())) {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(16.dp)) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

private val ROWS = mapOf(
    "days" to listOf("Lisbon" to "12 days", "Mina's birthday" to "31 days", "Marathon" to "96 days"),
    "closet" to listOf("Gray wool coat" to "Today", "Dark jeans" to "Today", "Red scarf" to "If it's windy", "Leather boots" to "Today"),
    "sound" to listOf("Rain on the stairs" to "0:42", "Morning market" to "1:10", "Mina laughing" to "0:08", "Last tram" to "0:31"),
    "quest" to listOf("Find a red door" to "Today", "A cat in a window" to "Found", "Something older than you" to "Found"),
    "tea" to listOf("Green tea" to "3:00", "Oolong" to "4:00", "Black tea" to "5:00"),
)
