package dev.miniapp.studio

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp

/** The blue of construction lines, `draftLine` in the design tokens. The app that holds Studio supplies it. */
val LocalDraftLine = staticCompositionLocalOf { Color.Unspecified }

/** The one main action. Its words are always Studio's own, never the builder's. */
@Composable
internal fun MainButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(
        text, onClick, modifier, enabled,
        MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, border = null,
    )

@Composable
internal fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) =
    WideButton(
        text, onClick, modifier, enabled, Color.Transparent, MaterialTheme.colorScheme.onSurface,
        BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
    )

@Composable
internal fun WideButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    container: Color,
    content: Color,
    border: BorderStroke?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = MaterialTheme.shapes.medium
    val focus = if (focused) Modifier.border(3.dp, MaterialTheme.colorScheme.tertiary, shape) else Modifier
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).then(focus),
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        border = border,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        interactionSource = interaction,
    ) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
internal fun SmallButton(text: String, onClick: () -> Unit) = TextButton(
    onClick = onClick,
    modifier = Modifier.heightIn(min = 48.dp),
    shape = MaterialTheme.shapes.small,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
) { Text(text) }

@Composable
internal fun IconAction(@DrawableRes icon: Int, description: String, enabled: Boolean = true, onClick: () -> Unit) =
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp), enabled = enabled) {
        Icon(painterResource(icon), description, Modifier.size(24.dp))
    }

@Composable
internal fun Heading(text: String, style: TextStyle = MaterialTheme.typography.titleLarge) =
    Text(text, Modifier.semantics { heading() }, style = style)

@Composable
internal fun Support(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), content = content) }

/** Text from the builder or the person: plain, with hidden characters visible, and in its own direction. */
@Composable
internal fun PlainText(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    val shown = remember(text) { plain(text) }
    Text(shown, modifier, style = style.copy(textDirection = TextDirection.Content))
}

/**
 * A titled list. The title is Studio's own, the lines may be the builder's.
 *
 * @param complete shows every line in full. Without it, a long list or line is cut, and says so.
 */
@Composable
internal fun PlainList(title: String, lines: List<String>, complete: Boolean = false) {
    if (lines.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Heading(title, MaterialTheme.typography.titleSmall)
        for (line in if (complete) lines else lines.take(MAX_LIST)) Text(
            "•  ${plainLine(line, if (complete) Int.MAX_VALUE else 300)}",
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
        )
        if (!complete && lines.size > MAX_LIST) Support("And ${lines.size - MAX_LIST} more")
    }
}

private const val MAX_LIST = 50

/** Marks a draft: lines that run past its corners. It needs 9 dp of free space around it. */
@Composable
internal fun Modifier.draftFrame(): Modifier {
    val color = LocalDraftLine.current.takeOrElse { MaterialTheme.colorScheme.tertiary }
    return drawWithContent {
        drawContent()
        val past = 9.dp.toPx()
        val width = 1.5.dp.toPx()
        for (x in listOf(0f, size.width)) drawLine(color, Offset(x, -past), Offset(x, size.height + past), width)
        for (y in listOf(0f, size.height)) drawLine(color, Offset(-past, y), Offset(size.width + past, y), width)
    }
}
