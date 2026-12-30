package dev.miniapp.screens

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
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
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.pressed

/*
 * The main screens, one step quieter than the shared parts in :design. Apps bring the color and the pictures. The
 * platform around them is ink on gray: one large thing on each screen, and three shapes. Round is for tools, a pill is for
 * doing something, and a rounded square is for a thing. The only outline is around a second action or a choice: flat
 * gray on gray looked switched off.
 */

/** The corner of a picture that is too small for the corner of a tile. */
val SmallPicture = RoundedCornerShape(14.dp)

@OptIn(ExperimentalTextApi::class)
private fun sans(weight: Int, width: Float) = FontFamily(
    Font(
        dev.miniapp.design.R.font.instrument_sans,
        FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(width)),
    ),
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
            TextStyle(
                fontFamily = family,
                fontSize = grown.dp.toSp(),
                lineHeight = (line.toFloat() / size).em,
                letterSpacing = tracking.em,
            )
        }
        usual.copy(
            displayLarge = large(NARROW, 112, 104, -0.04, 1.25f).copy(fontFeatureSettings = "tnum"),
            displaySmall = large(NARROW, 46, 48, -0.03, 1.4f).copy(fontFeatureSettings = "tnum"),
            headlineLarge = large(LEAD, 32, 38, -0.025, 1.5f),
        )
    }
    val shapes =
        MaterialTheme.shapes.copy(
            small = RoundedCornerShape(24.dp),
            medium = RoundedCornerShape(28.dp),
            large = RoundedCornerShape(24.dp),
            extraLarge = RoundedCornerShape(28.dp),
        )
    MaterialTheme(shapes = shapes, typography = type, content = content)
}

/** A shade that is quiet on the background and on a card alike. */
@Composable
internal fun quiet() = LocalPlatformColors.current.ink.copy(alpha = 0.08f)

private val COUNTED = Regex("(\\d) ")

/** One sentence that says what matters now. It takes the place of a title. The words between two stars stand out. */
@Composable
fun Lead(text: String, modifier: Modifier = Modifier) = Text(
    buildAnnotatedString {
        // A number stays on the line of what it counts.
        text.replace(COUNTED, "$1\u00A0").split('*').forEachIndexed { i, part ->
            if (i % 2 == 0) append(part) else withStyle(SpanStyle(fontFamily = STRONG)) { append(part) }
        }
    },
    modifier.semantics { heading() },
    style = MaterialTheme.typography.headlineLarge,
)

/** The outline of something to tap that is not the main thing. It fades with what it is around. */
@Composable
private fun outline(enabled: Boolean = true) =
    BorderStroke(1.dp, LocalPlatformColors.current.let { if (enabled) it.control else it.line })

/** A small action beside something else. [description] tells a screen reader what it belongs to. */
@Composable
fun SmallButton(text: String, onClick: () -> Unit, description: String? = null, enabled: Boolean = true) {
    val colors = LocalPlatformColors.current
    val touch = remember { MutableInteractionSource() }
    Surface(
        onClick,
        Modifier.pressed(touch, enabled).semantics { if (description != null) contentDescription = description },
        enabled,
        shape = MaterialTheme.shapes.small,
        color = colors.sheet,
        contentColor = if (enabled) colors.ink else colors.inkSoft,
        border = outline(enabled),
        interactionSource = touch,
    ) {
        Box(
            Modifier.heightIn(min = Size.TOUCH.dp).padding(horizontal = 18.dp, vertical = Space.S.dp),
            Alignment.Center,
        ) {
            Text(text, style = MaterialTheme.typography.titleSmall)
        }
    }
}

/** A tool of the screen itself, such as going back. Tools are round. */
@Composable
fun Tool(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Surface(
        onClick,
        Modifier.size(Size.TOUCH.dp).pressed(touch, to = 0.92f).semantics { contentDescription = description },
        shape = CircleShape,
        color = quiet(),
        contentColor = LocalPlatformColors.current.ink,
        interactionSource = touch,
    ) { Box(contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(22.dp)) } }
}

/** What is chosen is ink, so a choice never depends on color. */
@Composable
fun ChoiceChip(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = LocalPlatformColors.current
    val ground by animateColorAsState(if (selected) colors.ink else colors.sheet, Motion.tap(), label = "ground")
    val ink by animateColorAsState(if (selected) colors.sheet else colors.ink, Motion.tap(), label = "ink")
    val edge by animateColorAsState(
        if (selected) colors.ink else if (enabled) colors.control else colors.line,
        Motion.tap(),
        label = "edge",
    )
    val touch = remember { MutableInteractionSource() }
    val shape = MaterialTheme.shapes.small
    Box(
        Modifier.pressed(touch, enabled).clip(shape).selectable(
            selected,
            touch,
            LocalIndication.current,
            enabled,
            Role.RadioButton,
            onClick,
        ).background(ground).border(1.dp, edge, shape)
            .heightIn(min = Size.TOUCH.dp).padding(horizontal = 18.dp, vertical = Space.S.dp),
        Alignment.Center,
    ) { Text(text, color = ink, style = MaterialTheme.typography.titleSmall) }
}

/** One bar for each day, the last one today. They grow once, from left to right. */
@Composable
fun Bars(values: List<Int>, modifier: Modifier = Modifier) {
    val ink = LocalPlatformColors.current.ink
    val most = values.max().coerceAtLeast(1)
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(drawn) { drawn.animateTo(1f, tween(MotionMillis.INK_IN * 2, easing = FastOutSlowInEasing)) }
    val parts =
        values.mapIndexed { i, value ->
            animateFloatAsState(value.toFloat() / most, tween(MotionMillis.INK_IN, i * 20), label = "bar")
        }
    Canvas(modifier.semantics { contentDescription = "The last ${values.size} days: ${values.joinToString()}" }) {
        val gap = 6.dp.toPx()
        val wide = (size.width - gap * (parts.size - 1)) / parts.size
        parts.forEachIndexed { i, part ->
            val here = (drawn.value * 2 - i.toFloat() / parts.size).coerceIn(0f, 1f)
            // A day with nothing keeps a low bar, so it is seen as a day.
            val high = maxOf(size.height * part.value, 5.dp.toPx()) * here
            drawRoundRect(
                ink,
                Offset(i * (wide + gap), size.height - high),
                androidx.compose.ui.geometry.Size(wide, high),
                CornerRadius(minOf(5.dp.toPx(), high / 2)),
            )
        }
    }
}
