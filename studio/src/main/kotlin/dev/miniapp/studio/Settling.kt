package dev.miniapp.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import dev.miniapp.design.Motion
import dev.miniapp.design.reducedMotion
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The drawings above the talk. When they change between large and [slim], the height of this whole area follows once,
 * with one spring, and the talk below moves with it. Any other change of height, such as the keyboard's, is taken at once.
 */
@Composable
internal fun Settling(slim: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val still = reducedMotion()
    val scope = rememberCoroutineScope()
    val height = remember { Animatable(0f) }
    val was = remember { Was() }
    Layout(content, modifier.clipToBounds()) { measurables, constraints ->
        val inside = measurables.map { it.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)) }
        val full = inside.maxOfOrNull { it.height } ?: 0
        val to = full.toFloat()
        if (was.slim != null && was.slim != slim && !still) {
            // Until the spring has begun, this is as high as it was.
            val from = if (was.moving && was.begun) height.value else was.height.toFloat()
            was.moving = true
            was.begun = false
            was.from = from.roundToInt()
            was.to = to
            scope.launch {
                height.snapTo(from)
                was.begun = true
                height.animateTo(to, Motion.settle(1f))
                was.moving = false
            }
        } else if (was.moving && was.to != to) {
            // What is inside changed on the way. The same spring goes on to the new height.
            was.to = to
            scope.launch {
                height.animateTo(to, Motion.settle(1f))
                was.moving = false
            }
        }
        was.slim = slim
        // Read every time, so that the spring asks for a new measure.
        val sprung = height.value.roundToInt()
        val now = if (!was.moving) full else if (was.begun) sprung else was.from
        if (!was.moving) was.height = full
        layout(
            inside.maxOfOrNull {
                it.width
            } ?: constraints.minWidth,
            now.coerceIn(0, constraints.maxHeight),
        ) { inside.forEach { it.place(0, 0) } }
    }
}

/** What [Settling] measured last. Not state: only the spring asks for a new measure. */
private class Was {
    var slim: Boolean? = null
    var height = 0
    var moving = false
    var begun = false
    var from = 0
    var to = 0f
}
