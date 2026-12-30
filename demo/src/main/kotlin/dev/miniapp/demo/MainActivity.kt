package dev.miniapp.demo

import android.content.res.Configuration
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.miniapp.design.Motion
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.lastShown
import dev.miniapp.screens.AssistantPanel
import dev.miniapp.screens.AssistantState
import dev.miniapp.screens.FirstBar
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.Notice
import dev.miniapp.screens.Place
import dev.miniapp.screens.PlacesBar
import dev.miniapp.screens.UndoNotice
import dev.miniapp.screens.barHeight

class MainActivity : ComponentActivity() {
    val demo by lazy {
        fun touch(kind: Int): () -> Unit = { window.decorView.performHapticFeedback(kind) }
        Demo(lifecycleScope, touch(HapticFeedbackConstants.CLOCK_TICK), touch(HapticFeedbackConstants.CONFIRM))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val phone = LocalConfiguration.current
            val dark =
                demo.dark ?: (phone.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
            val look = remember(phone, dark) {
                Configuration(phone).apply {
                    uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or
                        if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                }
            }
            LaunchedEffect(dark) {
                val clear = Color.Transparent.toArgb()
                val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
                enableEdgeToEdge(bars, bars)
            }
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalConfiguration provides look,
                LocalDensity provides Density(density.density, demo.textSize ?: density.fontScale),
            ) { PlatformTheme { MainLook { Everything(demo) } } }
        }
    }

    // Holding the power button opens the assistant in the real product. An app can't use that key.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> {
            if (event.repeatCount == 0) demo.talk()
            true
        }
        KeyEvent.KEYCODE_VOLUME_DOWN -> {
            if (event.repeatCount == 0) demo.controls = !demo.controls
            true
        }
        else -> super.onKeyDown(keyCode, event)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Everything(demo: Demo) = Surface(color = MaterialTheme.colorScheme.background) {
    BackHandler(demo.stack.size > 1) { demo.back() }
    // Each screen keeps its place while another one is open.
    val pages = rememberSaveableStateHolder()
    Box(Modifier.fillMaxSize()) {
        val first = demo.first
        Column {
            val firstShown = lastShown(first)
            AnimatedVisibility(first != null) { firstShown?.let { FirstBar(it.part, it.parts, it::finish) } }
            // The bar of the first launch stands under the status bar already.
            val under = if (first == null) Modifier
            else Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            SharedTransitionLayout(Modifier.weight(1f).then(under)) {
                AnimatedContent(
                    demo.screen,
                    transitionSpec = { fadeIn(Motion.move()) togetherWith fadeOut(Motion.tap()) },
                    label = "screen",
                ) { screen ->
                    val startsAgain = screen == Screen.Discover || screen == Screen.You || screen == Screen.Make
                    pages.SaveableStateProvider(if (startsAgain) "$screen ${demo.again}" else screen.toString()) {
                        // An app grows out of its tile and returns to it.
                        val grow: @Composable (String) -> Modifier = { id ->
                            Modifier.sharedBounds(
                                rememberSharedContentState(id),
                                this@AnimatedContent,
                                boundsTransform = { _, _ -> Motion.settle() },
                                clipInOverlayDuringTransition = OverlayClip(MaterialTheme.shapes.large),
                            )
                        }
                        Show(demo, screen, grow)
                    }
                }
            }
        }
        OverTheScreens(demo)
    }
}

/** The bar of the four places, and what comes up over any screen. Each keeps what it says while it leaves. */
@Composable
private fun BoxScope.OverTheScreens(demo: Demo) {
    val place = lastShown(demo.place) ?: Place.HOME
    AnimatedVisibility(
        demo.place != null,
        Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically(Motion.settle()) { it },
        exit = slideOutVertically(Motion.settle()) { it },
    ) { PlacesBar(place, demo::goTo, waiting = Place.YOU.takeIf { demo.needs.isNotEmpty() }) }
    val answer = lastShown(demo.assistant) ?: AssistantState("", false)
    Rising(demo.assistant != null) {
        AssistantPanel(answer, demo::closeAssistant, onSettings = {
            demo.closeAssistant()
            demo.go(Screen.Access(LIFE))
        })
    }
    val notice = lastShown(demo.notice) ?: Notice("", "")
    AnimatedVisibility(
        demo.notice != null && demo.assistant == null,
        Modifier.align(Alignment.BottomCenter),
        enter = slideInVertically(Motion.settle()) { it } + fadeIn(Motion.move()),
        exit = slideOutVertically(Motion.settle()) { it } + fadeOut(Motion.move()),
    ) {
        val under = when {
            demo.place != null -> barHeight() + 8.dp
            demo.screen is Screen.Page || demo.screen is Screen.Care -> 84.dp
            else -> 12.dp
        }
        UndoNotice(
            notice,
            demo::undo,
            Modifier.safeDrawingPadding().padding(start = 16.dp, end = 16.dp, bottom = under),
        )
    }
    Rising(demo.controls) { Controls(demo) }
}

/** Only a fade. The sheet in it rises and lowers by itself. */
@Composable
private fun Rising(shown: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(shown, enter = fadeIn(Motion.move()), exit = fadeOut(Motion.move())) { content() }
