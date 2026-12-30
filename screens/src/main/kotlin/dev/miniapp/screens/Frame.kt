package dev.miniapp.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.Size
import dev.miniapp.design.Space

/** From here on, a layout made for normal text no longer fits. */
internal const val LARGE_TEXT = 1.5f

/** True for a phone on its side, where every row above or below the content costs a lot of it. */
@Composable
fun isShort(): Boolean = LocalConfiguration.current.screenHeightDp < 480

/** The room that the floating bar needs at the end of what scrolls. */
private val LocalUnderBar = compositionLocalOf { 0.dp }

/**
 * A title, the content and what stays at the bottom. The top bar grows with the text size, and a title that is too
 * long for one line ends in three dots.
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
    // What scrolls goes on under the floating bar.
    val around = if (!bar) WindowInsets.safeDrawing
    else WindowInsets.safeDrawing.exclude(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(around)) {
        // A screen that starts with its own words needs no empty row above them.
        if (title.isEmpty() && onBack == null && actions == null) Spacer(Modifier.height(Space.M.dp))
        else TitleRow(title, onBack, actions)
        val under = if (!bar) 0.dp
        else barHeight() + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        CompositionLocalProvider(LocalUnderBar provides under) {
            Column(Modifier.weight(1f).fillMaxWidth(), content = content)
        }
        if (bottom != null) Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.L.dp, vertical = Space.S.dp),
            content = bottom,
        )
    }
}

@Composable
private fun TitleRow(title: String, onBack: (() -> Unit)?, actions: (@Composable RowScope.() -> Unit)?) {
    val gap = if (isShort()) Space.XS.dp else Space.S.dp
    val style = MaterialTheme.typography.run { if (onBack == null) headlineLarge else titleMedium }
    // As high as one line of the title or a tool, whichever is more. So it is the same with and without a tool, and
    // what is below never moves when one appears.
    val line = with(LocalDensity.current) {
        val height = style.lineHeight
        if (height.isSp) height.toDp() else if (height.isEm) style.fontSize.toDp() * height.value else 0.dp
    }
    Row(
        Modifier.fillMaxWidth().height(maxOf(Size.TOUCH.dp, line) + gap * 2)
            .padding(horizontal = Space.L.dp, vertical = gap),
        Arrangement.spacedBy(Space.S.dp),
        Alignment.CenterVertically,
    ) {
        if (onBack != null) Tool(R.drawable.ic_back, "Back", onBack)
        if (title.isEmpty()) Spacer(Modifier.weight(1f))
        else Heading(
            title,
            Modifier.weight(1f).padding(start = if (onBack == null) 0.dp else Space.XS.dp),
            style,
            maxLines = 1,
        )
        actions?.invoke(this)
    }
}

/** Content that scrolls between the title and the bottom. */
@Composable
fun ColumnScope.Scrolling(
    modifier: Modifier = Modifier,
    state: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.weight(1f).fillMaxWidth().verticalScroll(state).padding(Space.L.dp)
        .padding(bottom = LocalUnderBar.current),
    content = content,
)
