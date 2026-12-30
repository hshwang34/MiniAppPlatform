package dev.miniapp.studio

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.Panel
import dev.miniapp.design.Size
import dev.miniapp.design.Support
import dev.miniapp.design.reducedMotion
import kotlinx.coroutines.flow.filter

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

/**
 * The card of something that became real. When it arrives, its outline is sketched in blue and then turns to ink,
 * once. After that, and for anyone who comes back, it is ink.
 *
 * @param onArrives called as the sketching begins, so that it is never begun twice.
 */
@Composable
internal fun ArrivedPanel(
    arrives: Boolean,
    onArrives: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalPlatformColors.current
    val shape = MaterialTheme.shapes.large
    val still = reducedMotion()
    val sketched = remember { Animatable(if (arrives && !still) 0f else 1f) }
    val inked = remember { Animatable(if (arrives && !still) 0f else 1f) }
    val due by rememberUpdatedState(arrives)
    val begins by rememberUpdatedState(onArrives)
    // Not started again when [arrives] turns false, which it does as soon as this begins.
    LaunchedEffect(sketched) {
        snapshotFlow { due }.filter { it }.collect {
            begins()
            if (still) return@collect
            sketched.snapTo(0f)
            inked.snapTo(0f)
            sketched.animateTo(1f, Motion.inkIn())
            inked.animateTo(1f, Motion.inkIn())
        }
    }
    SpacedPanel(
        modifier.drawWithCache {
            val around = PathMeasure().apply {
                setPath(
                    Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) },
                    false,
                )
            }
            val part = Path()
            val line = Stroke(OUTLINE.dp.toPx(), cap = StrokeCap.Round)
            onDrawWithContent {
                drawContent()
                part.rewind()
                around.getSegment(0f, around.length * sketched.value, part, true)
                drawPath(part, lerp(colors.draftLine, colors.ink, inked.value), style = line)
            }
        },
        content,
    )
}

private const val OUTLINE = 2

/** Text from the builder or the person: plain, with hidden characters visible, and in its own direction. */
@Composable
internal fun PlainText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    maxLines: Int = Int.MAX_VALUE,
) {
    val shown = remember(text) { plain(text) }
    Text(
        shown,
        modifier,
        style = style.copy(textDirection = TextDirection.Content),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Which items of the chat have been on the screen. A new one comes in once, and not again when it scrolls back. */
internal class Arrivals(here: Collection<String>) {
    private val seen = here.toHashSet()

    fun isNew(id: String) = id !in seen

    fun seen(ids: Collection<String>) {
        seen += ids
    }
}

/** A new item of the chat fades in and rises a little, once. Only how it is drawn changes, so nothing around it moves. */
@Composable
internal fun Entrance(fresh: Boolean, content: @Composable () -> Unit) {
    val still = reducedMotion()
    val there = remember { Animatable(if (fresh && !still) 0f else 1f) }
    LaunchedEffect(there) { there.animateTo(1f, Motion.move()) }
    Box(
        Modifier.graphicsLayer {
            alpha = there.value
            translationY = (1f - there.value) * RISE.dp.toPx()
        },
    ) { content() }
}

private const val RISE = 12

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
