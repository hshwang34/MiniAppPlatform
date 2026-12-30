package dev.miniapp.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.reducedMotion
import dev.miniapp.screens.Drawing
import dev.miniapp.screens.SmallButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * What is happening now, with the pencil line of something unfinished. While an app is built, the steps that the
 * builder has left behind stand above it. It never claims how much is left, and it is as high with one step as with many.
 */
@Composable
internal fun Working(conversation: Conversation, onStop: () -> Unit) {
    if (!conversation.isBuilding) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp),
            Arrangement.spacedBy(Space.M.dp),
            Alignment.CenterVertically,
        ) {
            Drawing()
            PlainText(
                conversation.working.orEmpty(),
                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (conversation.canStop) SmallButton("Stop", onStop)
        }
        return
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp)
            .background(LocalPlatformColors.current.sheet, MaterialTheme.shapes.large).padding(Space.L.dp),
        Arrangement.spacedBy(Space.S.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Building", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            conversation.buildStarted?.let { Elapsed(it) }
        }
        Steps(conversation.finished, conversation.working.orEmpty(), Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(Space.M.dp), verticalAlignment = Alignment.CenterVertically) {
            Support("You can leave. It keeps building.", Modifier.weight(1f))
            if (conversation.canStop) SmallButton("Stop", onStop)
        }
    }
}

/** How many steps of a build are in view: the one that is going on, and the last ones before it. */
private const val STEPS_SHOWN = 3

/**
 * The steps of a build, as the builder reported them and in its order. They fill the rows from the top. Once the rows
 * are full, each step moves up one place as the next begins. The room for all rows is there from the start.
 */
@Composable
private fun Steps(finished: List<String>, now: String, modifier: Modifier) {
    val style = MaterialTheme.typography.bodyLarge
    val row =
        with(LocalDensity.current) { maxOf(style.lineHeight.takeIf { it.isSp }?.toDp() ?: 24.dp, 24.dp) + Space.S.dp }
    val rowPx = with(LocalDensity.current) { row.toPx() }
    // Follows the number of steps, so the rows glide up one place and never jump.
    val at = remember { Animatable(finished.size.toFloat()) }
    LaunchedEffect(finished.size) { at.animateTo(finished.size.toFloat(), Motion.settle()) }
    Box(modifier.height(row * STEPS_SHOWN).clipToBounds()) {
        // One more than fits, so that the row that leaves is still there while it goes.
        val first = (finished.size - STEPS_SHOWN).coerceAtLeast(0)
        // Each step keeps its row from the time it is going on, so its check can be drawn in when it is done.
        for (i in first..finished.size) key(i) {
            Step(
                finished.getOrNull(i) ?: now,
                done = i < finished.size,
                Modifier.fillMaxWidth().height(row)
                    .graphicsLayer { translationY = (i - (at.value - (STEPS_SHOWN - 1)).coerceAtLeast(0f)) * rowPx },
            )
        }
    }
}

/** One step. What is going on has the working line and is read aloud. What is behind it has a check, in ink. */
@Composable
private fun Step(text: String, done: Boolean, modifier: Modifier) =
    Row(modifier, Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
        val ink = LocalPlatformColors.current.ink
        val still = reducedMotion()
        // A step that was already behind when the chat opened has its check at once.
        val checked = remember { Animatable(if (done || still) 1f else 0f) }
        LaunchedEffect(done) { if (done) checked.animateTo(1f, Motion.inkIn()) }
        Box(Modifier.width(STEP_MARK.dp), Alignment.CenterStart) {
            if (done) Canvas(Modifier.size(20.dp).semantics { contentDescription = "Done" }) {
                val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val check = Path().apply {
                    moveTo(size.width * 0.2f, size.height * 0.55f)
                    lineTo(size.width * 0.42f, size.height * 0.75f)
                    lineTo(size.width * 0.8f, size.height * 0.3f)
                }
                drawPath(check, ink, checked.value, stroke)
            } else Drawing(28.dp)
        }
        PlainText(
            text,
            if (done) Modifier.weight(1f) else Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            maxLines = 1,
        )
    }

/** Room for the check or the working line, so that all steps begin at the same place. */
private const val STEP_MARK = 40

/**
 * How long the build has taken, in whole minutes, so that it changes rarely. Nothing in the first minute, and nothing
 * when the phone's clock makes no sense of it.
 */
@Composable
private fun Elapsed(started: Long) {
    val minutes by produceState(minutesSince(started), started) {
        while (true) {
            delay(MINUTE - (System.currentTimeMillis() - started).mod(MINUTE) + 50)
            value = minutesSince(started)
        }
    }
    if (minutes in 1..MAX_MINUTES) Support(
        "$minutes min",
        Modifier.semantics { contentDescription = "Building for $minutes min" },
    )
}

private fun minutesSince(started: Long) = (System.currentTimeMillis() - started).floorDiv(MINUTE)

private const val MINUTE = 60_000L

/** Longer than any build may take. A time beyond it belongs to a build that this phone lost track of. */
private const val MAX_MINUTES = 60L
