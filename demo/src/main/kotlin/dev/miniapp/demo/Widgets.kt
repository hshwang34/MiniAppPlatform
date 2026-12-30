package dev.miniapp.demo

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MotionMillis
import dev.miniapp.screens.DesignArt

private val MOOD_COLORS = listOf(0xFFF0B02E, 0xFF79B56A, 0xFFC9B08C, 0xFF9790CF, 0xFFE07A68).map { Color(it) }

/** One filled shape of a drawing, on a square of 100. */
private class Shape(path: String, val color: Color) { val path = PathParser().parsePathString(path).toPath() }

private val GARMENTS = listOf(
    listOf(
        Shape(
            "M37 14 L50 21 L63 14 L78 22 L88 62 L78 65 L73 44 L74 108 L26 108 L27 44 L22 65 L12 62 L22 22Z",
            Color(0xFF59636E),
        ),
        Shape("M50 21 L41 15 L38 34 L50 58 L62 34 L59 15Z", Color(0xFF434C56)),
    ),
    listOf(
        Shape("M30 12H70L76 108H57L50 40L43 108H24Z", Color(0xFFB99B78)),
        Shape("M30 12H70L70.6 20H29.4Z", Color(0xFF9C8161)),
    ),
    listOf(
        Shape("M14 50 Q16 38 28 40 L42 56 Q60 60 66 70 V78 H14Z", Color(0xFF33302E)),
        Shape("M12 78H68V84H12Z", Color(0xFFD9D2C8)),
        Shape("M34 76 Q36 62 48 64 L62 80 Q80 84 86 94 V100 H34Z", Color(0xFF4A4643)),
        Shape("M32 100H88V106H32Z", Color(0xFFD9D2C8)),
    ),
)
/** Each app's picture of what it knows now, in the app's own colors. In the real product, the app itself draws this. */
@Composable
fun Widget(demo: Demo, id: String, wide: Boolean) {
    demo.designOf(id)?.let { return DesignArt(it, marks = demo.marks[id], pad = if (wide) 14.dp else 10.dp) }
    val dark = isSystemInDarkTheme()
    val ground = when (id) {
        LIFE -> if (dark) Color(0xFF1D171D) else Color(0xFFFBF8F6)
        "closet" -> Color(0xFFF3EFE8)
        "sound" -> Color(0xFF2A1D27)
        "quest" -> Color(0xFF1E5B45)
        "days" -> Color(0xFFF2C14E)
        else -> Color(0xFFF2C14E)
    }
    Box(Modifier.fillMaxSize().background(ground).padding(if (wide) 16.dp else 12.dp)) {
        when (id) {
            LIFE -> if (wide) Year(demo.today, Modifier.fillMaxSize()) else Month(demo.today, Modifier.fillMaxSize())
            "days" -> Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
                Fixed("12", 76.dp, Color(0xFF241A00))
                Fixed("days", 16.dp, Color(0xFF241A00), Modifier.padding(start = 6.dp, bottom = 12.dp))
            }
            "closet" -> Row(Modifier.fillMaxSize(), Arrangement.Center) {
                for (garment in GARMENTS) Drawing(
                    garment,
                    Modifier.weight(1f, fill = false).fillMaxHeight().aspectRatio(0.72f),
                )
            }
            "sound" -> Wave(Modifier.fillMaxSize())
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
        text,
        modifier,
        color,
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = size.toSp(),
            lineHeight = (size * 1.15f).toSp(),
            letterSpacing = (-0.02).em,
        ),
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
            val door =
                Path().apply {
                    moveTo(9f, 52f)
                    lineTo(9f, 17f)
                    quadraticTo(22f, -6f, 35f, 17f)
                    lineTo(35f, 52f)
                    close()
                }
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
                ink,
                Offset(x - across * 0.12f, y - down * 0.06f),
                Size(across * 1.24f, down * 1.12f),
                CornerRadius(across * 0.4f),
                style = Stroke(1.5.dp.toPx()),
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
            val color = if (day < 21) MOOD_COLORS[YEAR[334 + day]] else if (day == 21) today?.let {
                MOOD_COLORS[it]
            } ?: unset else later
            day(color, x + step * 0.08f, y + step * 0.08f, step * 0.84f, step * 0.84f)
            if (day == 21) drawRoundRect(
                ink,
                Offset(x, y),
                Size(step, step),
                CornerRadius(step * 0.3f),
                style = Stroke(1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun Wave(modifier: Modifier = Modifier) =
    Canvas(modifier.semantics { contentDescription = "Rain on the stairs, 42 seconds" }) {
        val bars = listOf(4, 9, 14, 8, 20, 30, 24, 38, 44, 32, 40, 26, 34, 46, 30, 20, 28, 16, 22, 12, 7, 10)
        val step = size.width / bars.size
        bars.forEachIndexed { i, bar ->
            val half = size.height * bar / 100f
            val x = step * (i + 0.5f)
            drawLine(
                Color(if (i < 9) 0xFFFFB59E else 0xFF6E5A66),
                Offset(x, size.height / 2 - half),
                Offset(x, size.height / 2 + half),
                step * 0.42f,
                StrokeCap.Round,
            )
        }
    }

/** What opens when a tile is tapped. */
@Composable
fun SampleApp(demo: Demo, id: String) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        val design = demo.designOf(id)
        Surface(
            Modifier.fillMaxWidth().height(if (id == LIFE) 150.dp else 220.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Widget(demo, id, wide = true)
        }
        for (fact in design?.does.orEmpty()) Text(fact, style = MaterialTheme.typography.titleSmall)
        if (id == LIFE) {
            Heading("How was today?", Modifier.padding(top = 8.dp), MaterialTheme.typography.headlineLarge)
            MOODS.forEachIndexed { i, mood ->
                val on = demo.today == i
                Surface(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).selectable(on, role = Role.RadioButton) {
                        demo.setMood(i)
                    },
                    shape = MaterialTheme.shapes.large,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        Modifier.heightIn(min = 60.dp).padding(horizontal = 20.dp),
                        Arrangement.spacedBy(16.dp),
                        Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(32.dp).background(MOOD_COLORS[i], RoundedCornerShape(9.dp)))
                        Text(mood, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        } else if (design != null) design.glyph.items.forEachIndexed { i, item ->
            val open = i in demo.marks[id].orEmpty()
            Row(
                Modifier.fillMaxWidth().toggleable(!open, role = Role.Checkbox) { demo.mark(id, i) }.heightIn(
                    min = 56.dp,
                ),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterVertically,
            ) {
                val color by animateColorAsState(
                    design.colors.let { if (open) it.accent else it.main },
                    tween(MotionMillis.MOVE),
                    label = "item",
                )
                Box(Modifier.size(14.dp).background(color, CircleShape))
                Text(item, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(if (open) design.glyph.todo else design.glyph.done, style = MaterialTheme.typography.bodySmall)
            }
        } else for ((name, detail) in ROWS.getValue(id)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(16.dp)) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }

private val ROWS = mapOf(
    "days" to listOf("Lisbon" to "12 days", "Theo's birthday" to "31 days", "Marathon" to "96 days"),
    "closet" to listOf(
        "Gray wool coat" to "Today",
        "Dark jeans" to "Today",
        "Red scarf" to "If it's windy",
        "Leather boots" to "Today",
    ),
    "sound" to listOf(
        "Rain on the stairs" to "0:42",
        "Morning market" to "1:10",
        "Theo laughing" to "0:08",
        "Last tram" to "0:31",
    ),
    "quest" to listOf(
        "Find a red door" to "Today",
        "A cat in a window" to "Found",
        "Something older than you" to "Found",
    ),
)
