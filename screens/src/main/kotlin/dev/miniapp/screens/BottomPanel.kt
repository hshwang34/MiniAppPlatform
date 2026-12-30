package dev.miniapp.screens

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Space
import dev.miniapp.design.reducedMotion
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A sheet that rises over the screen. It is part of the same window, so it follows the same text size and colors.
 * Pulling it down, Back, the close button and a tap beside it all lower it first and then tell [onClose]. A caller
 * that fades it in and out can go on doing so: the fade and the rise read as one movement.
 */
@Composable
fun BottomPanel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val still = reducedMotion()
    // How far below its place it starts, as a part of its own height.
    val below = remember { Animatable(if (still) 0f else 1f) }
    var shown by remember { mutableStateOf(still) }
    LaunchedEffect(below) { shown = true; below.animateTo(0f, Motion.settle()) }
    // How far the finger has pulled it down, in pixels.
    var pulled by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }
    // How far a back gesture has come.
    val back = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    val dim by animateFloatAsState(if (shown && !leaving) 1f else 0f, Motion.move(), label = "dim")

    fun settle(to: Float, speed: Float, then: suspend () -> Unit = {}) {
        settling?.cancel()
        settling = scope.launch { animate(pulled, to, speed, Motion.settle()) { value, _ -> pulled = value }; then() }
    }
    fun leave(speed: Float = 0f) {
        if (leaving) return
        leaving = true
        settle(height.toFloat(), speed) {
            close()
            // Whoever keeps it open after all gets it back.
            delay(MotionMillis.MOVE * 2L)
            leaving = false
            back.snapTo(0f)
            settle(0f, 0f)
        }
    }
    PredictiveBackHandler { progress ->
        try {
            progress.collect { if (!leaving) back.snapTo(it.progress) }
            leave()
        } catch (e: CancellationException) {
            scope.launch { back.animateTo(0f, Motion.settle()) }
            throw e
        }
    }
    val fast = with(LocalDensity.current) { 600.dp.toPx() }
    val pull = remember(fast) {
        object : NestedScrollConnection {
            // Going up again brings the panel back before anything in it scrolls.
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0f || pulled <= 0f || leaving) return Offset.Zero
                val to = (pulled + available.y).coerceAtLeast(0f)
                return Offset(0f, to - pulled).also { pulled = to }
            }
            // Only what the content didn't need pulls the panel down.
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f || leaving) return Offset.Zero
                settling?.cancel()
                pulled += available.y
                return Offset(0f, available.y)
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pulled <= 0f || leaving) return Velocity.Zero
                if (available.y > fast || available.y >= 0f && pulled > height * 0.35f) leave(available.y) else settle(0f, available.y)
                return available
            }
        }
    }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        Box(
            Modifier.fillMaxSize().drawBehind {
                val away = if (height > 0) (pulled / height).coerceIn(0f, 1f) else 0f
                drawRect(Color.Black, alpha = 0.32f * dim * (1 - away) * (1 - 0.5f * back.value))
            }.pointerInput(Unit) { detectTapGestures { leave() } },
        )
        Surface(
            // It never reaches under the status bar. Taps on the panel stay on the panel.
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).fillMaxWidth().onSizeChanged { height = it.height }
                .graphicsLayer {
                    // A back gesture lowers it and makes it a little smaller, so it is clear what Back will close.
                    translationY = size.height * below.value + pulled + 24.dp.toPx() * back.value
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleX = 1 - 0.06f * back.value; scaleY = scaleX
                }
                .nestedScroll(pull).semantics { paneTitle = title; dismiss { leave(); true } }.pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .verticalScroll(rememberScrollState()).padding(horizontal = Space.L.dp).padding(bottom = Space.L.dp),
            ) {
                // Says that it can be pulled down. The close button says the same to a screen reader.
                Box(Modifier.padding(vertical = Space.S.dp).align(Alignment.CenterHorizontally).size(32.dp, 4.dp).background(LocalPlatformColors.current.line, CircleShape))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading(title, Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                    Tool(R.drawable.ic_close, "Close") { leave() }
                }
                content()
            }
        }
    }
}
