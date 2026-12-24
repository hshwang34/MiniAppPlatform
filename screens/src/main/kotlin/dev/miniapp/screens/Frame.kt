package dev.miniapp.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.Space

/** From here on, a layout made for normal text no longer fits. */
internal const val LARGE_TEXT = 1.5f

/** True for a phone on its side, where every row above or below the content costs a lot of it. */
@Composable
fun isShort(): Boolean = LocalConfiguration.current.screenHeightDp < 480

/** The room that the floating bar needs at the end of what scrolls. */
private val LocalUnderBar = compositionLocalOf { 0.dp }

/**
 * A title, the content and what stays at the bottom. The top bar grows with the text.
 *
 * @param title empty where the screen starts with a sentence of its own.
 * @param bar true if the bar with the four places floats over this screen.
 * @param onBack null on the first screen, whose title is larger.
 */
@Composable
fun Frame(
    title: String,
    onBack: (() -> Unit)? = null,
    bar: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
    // It paints the background, so it also says which color can be read on it. Text would be black in dark mode.
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            // What scrolls goes on under the floating bar.
            .windowInsetsPadding(if (bar) WindowInsets.safeDrawing.exclude(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else WindowInsets.safeDrawing),
    ) {
        val gap = if (isShort()) Space.XS.dp else Space.S.dp
        // A screen that starts with its own words needs no empty row above them.
        if (title.isEmpty() && onBack == null && actions == null) Spacer(Modifier.height(Space.M.dp))
        else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp + gap * 2).padding(horizontal = Space.L.dp, vertical = gap), Arrangement.spacedBy(Space.S.dp), Alignment.CenterVertically) {
            if (onBack != null) Tool(R.drawable.ic_back, "Back", onBack)
            if (title.isEmpty()) Spacer(Modifier.weight(1f)) else Heading(
                title, Modifier.weight(1f).padding(start = if (onBack == null) 0.dp else Space.XS.dp),
                if (onBack == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium,
            )
            actions?.invoke(this)
        }
        val under = if (bar) barHeight() + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
        CompositionLocalProvider(LocalUnderBar provides under) { Column(Modifier.weight(1f).fillMaxWidth(), content = content) }
        if (bottom != null) Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp),
            content = bottom,
        )
    }
}

/** Content that scrolls between the title and the bottom. */
@Composable
fun ColumnScope.Scrolling(modifier: Modifier = Modifier, state: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.weight(1f).fillMaxWidth().verticalScroll(state).padding(Space.L.dp).padding(bottom = LocalUnderBar.current), content = content)

/** Something that rises over the screen. It is part of the same window, so it follows the same text size and colors. */
@Composable
fun BottomPanel(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))
                .pointerInput(onClose) { detectTapGestures { onClose() } },
        )
        Surface(
            // Taps on the panel stay on the panel.
            Modifier.fillMaxWidth().semantics { paneTitle = title }.pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .verticalScroll(rememberScrollState()).padding(Space.L.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading(title, Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                    Tool(R.drawable.ic_close, "Close", onClose)
                }
                content()
            }
        }
    }
}
