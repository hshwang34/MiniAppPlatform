package dev.miniapp.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors

/*
 * The main screens, one step quieter than the shared parts in :design. Apps bring the color and the pictures. The
 * platform around them is ink on gray: one large thing on each screen, no outlines, and three shapes. Round is for
 * tools, a pill is for doing something, and a rounded square is for a thing.
 */

/** The corner of a picture that is too small for the corner of a tile. */
internal val SmallPicture = RoundedCornerShape(14.dp)

@OptIn(ExperimentalTextApi::class)
private fun sans(weight: Int, width: Float) = FontFamily(
    Font(dev.miniapp.design.R.font.instrument_sans, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width))),
)
private val LEAD = sans(420, 100f)
private val STRONG = sans(640, 100f)
private val NARROW = sans(430, 75f)

/** Goes inside the platform's theme. Its colors stay as they are. */
@Composable
fun MainLook(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val usual = MaterialTheme.typography
    val type = remember(density, usual) {
        // Large words are readable long before they are twice as large, so they stop growing earlier. The phone already
        // enlarges large text less than small text, so the size is set in dp and turned back.
        fun large(family: FontFamily, size: Int, line: Int, tracking: Double, most: Float) = with(density) {
            val grown = size * fontScale.coerceAtMost(most)
            TextStyle(fontFamily = family, fontSize = grown.dp.toSp(), lineHeight = (line.toFloat() / size).em, letterSpacing = tracking.em)
        }
        usual.copy(
            displayLarge = large(NARROW, 112, 104, -0.04, 1.25f).copy(fontFeatureSettings = "tnum"),
            displaySmall = large(NARROW, 46, 48, -0.03, 1.4f).copy(fontFeatureSettings = "tnum"),
            headlineLarge = large(LEAD, 32, 38, -0.025, 1.5f),
        )
    }
    val shapes = MaterialTheme.shapes.copy(small = RoundedCornerShape(24.dp), medium = RoundedCornerShape(28.dp), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp))
    MaterialTheme(shapes = shapes, typography = type, content = content)
}

/** A shade that is quiet on the background and on a card alike. */
@Composable
internal fun quiet() = LocalPlatformColors.current.ink.copy(alpha = 0.08f)

private val COUNTED = Regex("(\\d) ")

/** One sentence that says what matters now. It takes the place of a title. The words between two stars stand out. */
@Composable
internal fun Lead(text: String, modifier: Modifier = Modifier) = Text(
    buildAnnotatedString {
        // A number stays on the line of what it counts.
        text.replace(COUNTED, "$1\u00A0").split('*').forEachIndexed { i, part -> if (i % 2 == 0) append(part) else withStyle(SpanStyle(fontFamily = STRONG)) { append(part) } }
    },
    modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge,
)

@Composable
internal fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(text, onClick, modifier, enabled, buttonColors(quiet(), MaterialTheme.colorScheme.onSurface))

/** A small action beside something else. [description] tells a screen reader what it belongs to. */
@Composable
internal fun SmallButton(text: String, onClick: () -> Unit, description: String? = null, enabled: Boolean = true) = Surface(
    onClick, Modifier.semantics { if (description != null) contentDescription = description }, enabled,
    shape = MaterialTheme.shapes.small, color = quiet(), contentColor = LocalPlatformColors.current.let { if (enabled) it.ink else it.inkSoft },
) {
    Box(Modifier.heightIn(min = Size.TOUCH.dp).padding(horizontal = 18.dp, vertical = Space.S.dp), Alignment.Center) { Text(text, style = MaterialTheme.typography.titleSmall) }
}

/** A tool of the screen itself, such as going back. Tools are round. */
@Composable
internal fun Tool(@DrawableRes icon: Int, description: String, onClick: () -> Unit) = Surface(
    onClick, Modifier.size(Size.TOUCH.dp).semantics { contentDescription = description }, shape = CircleShape, color = quiet(), contentColor = LocalPlatformColors.current.ink,
) { Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(22.dp)) } }

/** What is chosen is ink, so a choice never depends on color. */
@Composable
fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalPlatformColors.current
    val ground by animateColorAsState(if (selected) colors.ink else quiet(), tween(MotionMillis.TAP), label = "ground")
    val ink by animateColorAsState(if (selected) colors.sheet else colors.ink, tween(MotionMillis.TAP), label = "ink")
    Box(
        Modifier.clip(MaterialTheme.shapes.small).selectable(selected, role = Role.RadioButton, onClick = onClick).background(ground)
            .heightIn(min = Size.TOUCH.dp).padding(horizontal = 18.dp, vertical = Space.S.dp), Alignment.Center,
    ) { Text(text, color = ink, style = MaterialTheme.typography.titleSmall) }
}

/** One pencil stroke for each day. They are drawn once, from left to right. The thick one is today. */
@Composable
internal fun Strokes(values: List<Int>, modifier: Modifier = Modifier) {
    val colors = LocalPlatformColors.current
    val most = values.max().coerceAtLeast(1)
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(drawn) { drawn.animateTo(1f, tween(MotionMillis.INK_IN * 2, easing = FastOutSlowInEasing)) }
    val parts = values.mapIndexed { i, value -> animateFloatAsState(value.toFloat() / most, tween(MotionMillis.INK_IN, i * 20), label = "stroke") }
    Canvas(modifier.semantics { contentDescription = "The last seven days: ${values.joinToString()}" }) {
        val lean = 7.dp.toPx()
        val room = 4.dp.toPx()
        parts.forEachIndexed { i, part ->
            val x = room + (size.width - lean - 2 * room) * i / (parts.size - 1)
            val here = (drawn.value * 2 - i.toFloat() / parts.size).coerceIn(0f, 1f)
            if (here <= 0f) return@forEachIndexed
            val high = (size.height - 2 * room) * part.value * here
            val now = i == parts.lastIndex
            drawLine(
                if (now) colors.ink else colors.control, Offset(x, size.height - room), Offset(x + lean * high / size.height, size.height - room - high),
                (if (now) 6.dp else 2.5.dp).toPx(), StrokeCap.Round,
            )
        }
    }
}
