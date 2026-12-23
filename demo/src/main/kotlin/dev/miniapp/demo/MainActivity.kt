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
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.miniapp.design.ChoiceChip
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.PlatformTheme
import dev.miniapp.screens.AccessScreen
import dev.miniapp.screens.AppScreen
import dev.miniapp.screens.AssistantPanel
import dev.miniapp.screens.AssistantState
import dev.miniapp.screens.BottomPanel
import dev.miniapp.screens.BuildScreen
import dev.miniapp.screens.ChatActions
import dev.miniapp.screens.GalleryAppScreen
import dev.miniapp.screens.HistoryScreen
import dev.miniapp.screens.HomeActions
import dev.miniapp.screens.HomeScreen
import dev.miniapp.screens.LayoutsScreen
import dev.miniapp.screens.MakeScreen
import dev.miniapp.screens.Notice
import dev.miniapp.screens.TileStatus
import dev.miniapp.screens.UndoNotice

class MainActivity : ComponentActivity() {
    val demo by lazy {
        Demo(lifecycleScope) { window.decorView.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val phone = LocalConfiguration.current
            val dark = demo.dark ?: (phone.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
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
            ) { PlatformTheme { Everything(demo) } }
        }
    }

    // Holding the power button opens the assistant in the real product. An app can't use that key.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> { if (event.repeatCount == 0) demo.talk(); true }
        KeyEvent.KEYCODE_VOLUME_DOWN -> { if (event.repeatCount == 0) demo.controls = !demo.controls; true }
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
        SharedTransitionLayout {
            AnimatedContent(demo.screen, transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) }, label = "screen") { screen -> pages.SaveableStateProvider(screen.toString()) {
                // An app grows out of its tile and returns to it.
                val grow: @Composable (String) -> Modifier = { id ->
                    Modifier.sharedBounds(
                        rememberSharedContentState(id), this@AnimatedContent, boundsTransform = { _, _ -> tween(320) },
                        clipInOverlayDuringTransition = OverlayClip(MaterialTheme.shapes.large),
                    )
                }
                Show(demo, screen, grow)
            } }
        }
        val answer = remember { mutableStateOf(AssistantState("", false)) }
        demo.assistant?.let { answer.value = it }
        Rising(demo.assistant != null) {
            AssistantPanel(answer.value, demo::closeAssistant, onSettings = {
                demo.closeAssistant()
                demo.go(Screen.Access(LIFE, justMade = false))
            })
        }
        var last by remember { mutableStateOf(Notice("", "")) }
        demo.notice?.let { last = it }
        AnimatedVisibility(
            demo.notice != null && demo.assistant == null, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(260)) { it } + fadeIn(tween(160)), exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(200)),
        ) { UndoNotice(last, demo::undo, Modifier.safeDrawingPadding().padding(start = 16.dp, end = 16.dp, bottom = if (demo.screen == Screen.Home) 80.dp else 12.dp)) }
        Rising(demo.controls) { Controls(demo) }
    }
}

@Composable
private fun Rising(shown: Boolean, content: @Composable () -> Unit) = AnimatedVisibility(
    shown, enter = fadeIn(tween(160)) + slideInVertically(tween(260)) { it / 6 }, exit = fadeOut(tween(160)) + slideOutVertically(tween(200)) { it / 6 },
) { content() }

@Composable
private fun Show(demo: Demo, screen: Screen, grow: @Composable (String) -> Modifier) {
    val art: @Composable (String) -> Unit = { Widget(demo, it, wide = false) }
    val making: @Composable () -> Unit = {
        if (demo.making.base() == PLANTS) PlantsInTheMaking(demo.progress()) else InTheMaking(demo, demo.making, demo.progress())
    }
    when (screen) {
        Screen.Home -> HomeScreen(
            demo.home,
            HomeActions(
                open = demo::open, access = { demo.doneArranging(); demo.go(Screen.Access(it, false)) }, make = demo::make,
                history = { demo.go(Screen.History) }, arrange = demo::arrange, select = demo::select, move = demo::move,
                resize = demo::resize, undoStep = demo::undoStep, done = demo::doneArranging,
            ),
            tileMotion = grow,
        ) { id, wide ->
            if (demo.home.tiles.orEmpty().firstOrNull { it.id == id }?.status == TileStatus.DRAFT) making() else Widget(demo, id, wide)
        }
        Screen.Make -> MakeScreen(
            demo.chat, ChatActions(demo::back, demo::type, demo::dictate, demo::stopDictating, demo::send, demo::choose),
            demo.gallery(), { demo.go(Screen.Pick(it)) }, art,
        )
        is Screen.Pick -> GalleryAppScreen(
            demo.sample(screen.app), demo::back, onTry = { demo.go(Screen.Open(screen.app, sample = true)) },
            onCopy = { demo.copy(screen.app) }, onOpen = { demo.open(screen.app) },
        ) { Widget(demo, screen.app, wide = true) }
        Screen.Layouts -> LayoutsScreen(LAYOUTS, demo::back, { demo.startBuild() }, demo::back) { LayoutArt(it) }
        Screen.Build -> demo.build?.let { BuildScreen(it, demo::back, demo::stopBuild, demo::chooseFix, demo::fix, making) }
        is Screen.Access -> AccessScreen(
            demo.nameOf(screen.app), screen.justMade, demo.canRead[screen.app] == true, demo.canChange[screen.app] == true,
            { demo.canRead[screen.app] = it }, { demo.canChange[screen.app] = it }, { demo.open(screen.app) }, demo::back,
        ) { Widget(demo, screen.app, wide = true) }
        is Screen.Open -> Box(if (screen.sample) Modifier else grow(screen.app)) {
            Box(Modifier.background(MaterialTheme.colorScheme.background)) {
                AppScreen(demo.nameOf(screen.app), demo::back, { demo.go(Screen.Access(screen.app, false)) }) { SampleApp(demo, screen.app, screen.sample) }
            }
        }
        Screen.History -> HistoryScreen(demo.history, demo::back) { demo.undo() }
    }
}

/** Chooses what to look at. It is not part of the design. */
@Composable
private fun Controls(demo: Demo) = BottomPanel("Preview", { demo.controls = false }) {
    @Composable fun choices(title: String, vararg options: Triple<String, Boolean, () -> Unit>) {
        Heading(title, Modifier.padding(top = 12.dp), MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((name, on, pick) in options) ChoiceChip(name, on, onClick = pick) }
    }
    choices(
        "Start again with", Triple("Five apps", false) { demo.fill() }, Triple("No apps", false) { demo.empty() },
        Triple("Every tile state", false) { demo.everyState() },
    )
    choices(
        "The next app", Triple("Goes well", !demo.problemNext) { demo.problemNext = false },
        Triple("Needs an answer", demo.problemNext) { demo.problemNext = true },
    )
    choices(
        "Colors", Triple("Phone", demo.dark == null) { demo.dark = null }, Triple("Light", demo.dark == false) { demo.dark = false },
        Triple("Dark", demo.dark == true) { demo.dark = true },
    )
    choices(
        "Text", Triple("Phone", demo.textSize == null) { demo.textSize = null }, Triple("Largest", demo.textSize == 2f) { demo.textSize = 2f },
    )
    MainButton("Talk to the assistant", { demo.talk() }, Modifier.padding(top = 16.dp))
}
