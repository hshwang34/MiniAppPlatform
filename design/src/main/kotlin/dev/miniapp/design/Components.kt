package dev.miniapp.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The one main action of a screen. */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(text, onClick, modifier, enabled, buttonColors(MaterialTheme.colorScheme.primary, onPrimary()))

/** A second action. Its outline says that it can be tapped, on the background and on a card alike. */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(
        text, onClick, modifier, enabled, buttonColors(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurface),
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.run { if (enabled) outline else outlineVariant }),
    )

/** How much smaller something is under the finger. */
const val PRESSED = 0.97f

/**
 * Gives way a little under the finger and comes back when it leaves. Only what is seen changes, so the tap itself is
 * never held up.
 */
@Composable
fun Modifier.pressed(touch: InteractionSource, enabled: Boolean = true, to: Float = PRESSED): Modifier {
    val down by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down && enabled) to else 1f, Motion.tap(), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable
private fun onPrimary() = MaterialTheme.colorScheme.onPrimary

/** The colors of a button that is on. While it is off, it is always gray. */
@Composable
fun buttonColors(container: Color, content: Color) = ButtonDefaults.buttonColors(
    containerColor = container,
    contentColor = content,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** The shape that all full-width buttons share. Use [MainButton] or [QuietButton] where one of them fits. */
@Composable
fun WideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: ButtonColors,
    border: BorderStroke? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = MaterialTheme.shapes.medium
    val ink = MaterialTheme.colorScheme.onSurface
    // Outside the button with a gap, because the main button is ink too.
    val focus = if (!focused) Modifier else Modifier.drawBehind {
        val gap = 4.dp.toPx()
        drawRoundRect(
            ink, Offset(-gap, -gap), size.copy(size.width + 2 * gap, size.height + 2 * gap),
            CornerRadius(20.dp.toPx()), Stroke(2.dp.toPx()),
        )
    }
    Button(
        onClick = onClick,
        // At least this high, so that large text makes it taller and is never cut.
        modifier = modifier.fillMaxWidth().heightIn(min = Size.BUTTON.dp).pressed(interaction, enabled).then(focus),
        enabled = enabled,
        shape = shape,
        colors = colors,
        border = border,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        interactionSource = interaction,
    ) { Text(text, textAlign = TextAlign.Center) }
}

/** A small action beside something else. [description] tells a screen reader what it belongs to. */
@Composable
fun SmallButton(text: String, onClick: () -> Unit, description: String? = null, enabled: Boolean = true) {
    val touch = remember { MutableInteractionSource() }
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = Size.TOUCH.dp).pressed(touch, enabled)
            .semantics { if (description != null) contentDescription = description },
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.run { if (enabled) outline else outlineVariant }),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        interactionSource = touch,
    ) { Text(text) }
}

@Composable
fun IconAction(@DrawableRes icon: Int, description: String, onClick: () -> Unit) =
    IconButton(onClick = onClick, modifier = Modifier.size(Size.TOUCH.dp)) {
        Icon(painterResource(icon), description, Modifier.size(Size.ICON.dp))
    }

@Composable
fun ChoiceChip(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) = FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(text) },
    enabled = enabled,
    shape = MaterialTheme.shapes.small,
    border = FilterChipDefaults.filterChipBorder(enabled, selected, borderColor = MaterialTheme.colorScheme.outline),
)

/** @param maxLines where the room is fixed, the end of a long title gives way to three dots. A screen reader still gets all of it. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleLarge, maxLines: Int = Int.MAX_VALUE) =
    Text(text, modifier.semantics { heading() }, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

/** A line of less important text. */
@Composable
fun Support(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable () -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
) { Column(Modifier.padding(Space.L.dp)) { content() } }

/** Says what went wrong. It is read aloud, because it can appear far from what was tapped. */
@Composable
fun ProblemCard(message: String?, onDismiss: () -> Unit) {
    if (message == null) return
    Panel(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(message)
        SmallButton("Dismiss", onDismiss)
    }
}
