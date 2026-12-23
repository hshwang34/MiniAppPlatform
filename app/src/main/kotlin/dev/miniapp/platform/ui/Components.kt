package dev.miniapp.platform.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** The one main action of a screen. */
@Composable
fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(text, onClick, modifier, enabled, colors(MaterialTheme.colorScheme.primary, onPrimary()), border = null)

@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(
        text, onClick, modifier, enabled, colors(Color.Transparent, MaterialTheme.colorScheme.onSurface),
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
    )

/** Approves a change the assistant suggested. Nothing else on a screen may be filled with blue. */
@Composable
internal fun ApproveButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean) {
    val platform = LocalPlatformColors.current
    WideButton(text, onClick, modifier, enabled, colors(platform.draftFill, platform.onDraft), border = null)
}

@Composable
private fun onPrimary() = MaterialTheme.colorScheme.onPrimary

@Composable
private fun colors(container: Color, content: Color) = ButtonDefaults.buttonColors(
    containerColor = container,
    contentColor = content,
    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun WideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    colors: ButtonColors,
    border: BorderStroke?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = MaterialTheme.shapes.medium
    val focus = if (focused) Modifier.border(3.dp, LocalPlatformColors.current.draftText, shape) else Modifier
    Button(
        onClick = onClick,
        // At least this high, so that large text makes it taller and is never cut.
        modifier = modifier.fillMaxWidth().heightIn(min = Size.BUTTON.dp).then(focus),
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
fun SmallButton(text: String, onClick: () -> Unit, description: String? = null) = TextButton(
    onClick = onClick,
    modifier = Modifier.heightIn(min = Size.TOUCH.dp)
        .semantics { if (description != null) contentDescription = description },
    shape = MaterialTheme.shapes.small,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
) { Text(text) }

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

@Composable
fun Heading(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.titleLarge) =
    Text(text, modifier.semantics { heading() }, style = style)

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

/** Marks a draft: lines that run past its corners. It needs [Size.DRAFT_OVERRUN] of free space around it. */
internal fun Modifier.draftFrame(color: Color) = drawWithContent {
    drawContent()
    val past = Size.DRAFT_OVERRUN.dp.toPx()
    val width = Size.DRAFT_STROKE.dp.toPx()
    for (x in listOf(0f, size.width)) drawLine(color, Offset(x, -past), Offset(x, size.height + past), width)
    for (y in listOf(0f, size.height)) drawLine(color, Offset(-past, y), Offset(size.width + past, y), width)
}
