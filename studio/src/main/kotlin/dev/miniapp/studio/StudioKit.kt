package dev.miniapp.studio

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Panel
import dev.miniapp.design.Size
import dev.miniapp.design.Support

/** Like the shared icon button, for an action that is not always possible. */
@Composable
internal fun SwitchableIcon(@DrawableRes icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) =
    IconButton(onClick = onClick, modifier = Modifier.size(Size.TOUCH.dp), enabled = enabled) {
        Icon(painterResource(icon), description, Modifier.size(Size.ICON.dp))
    }

/** The shared card, for several paragraphs. */
@Composable
internal fun SpacedPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Panel(modifier) { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }

/** Text from the builder or the person: plain, with hidden characters visible, and in its own direction. */
@Composable
internal fun PlainText(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    val shown = remember(text) { plain(text) }
    Text(shown, modifier, style = style.copy(textDirection = TextDirection.Content))
}

/**
 * A titled list. The title is Studio's own, the lines may be the builder's.
 * A long list or line is cut, and says so. The platform's install screen shows everything.
 */
@Composable
internal fun PlainList(title: String, lines: List<String>) {
    if (lines.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Heading(title, style = MaterialTheme.typography.titleSmall)
        for (line in lines.take(MAX_LIST)) PlainText("•  ${plainLine(line, 300)}")
        if (lines.size > MAX_LIST) Support("And ${lines.size - MAX_LIST} more")
    }
}

private const val MAX_LIST = 50

/** Marks a draft: lines that run past its corners. It needs 9 dp of free space around it. */
@Composable
internal fun Modifier.draftFrame(): Modifier {
    val color = LocalPlatformColors.current.draftLine
    return drawWithContent {
        drawContent()
        val past = 9.dp.toPx()
        val width = 1.5.dp.toPx()
        for (x in listOf(0f, size.width)) drawLine(color, Offset(x, -past), Offset(x, size.height + past), width)
        for (y in listOf(0f, size.height)) drawLine(color, Offset(-past, y), Offset(size.width + past, y), width)
    }
}
