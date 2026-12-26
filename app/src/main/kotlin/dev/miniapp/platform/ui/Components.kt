package dev.miniapp.platform.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.Motion
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors
import kotlinx.coroutines.delay

// What stands for a decision stays in the platform, and out of the design module that the companion app uses too.

/** Approves a change the assistant suggested. Nothing else on a screen may be filled with blue. */
@Composable
internal fun ApproveButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean) {
    val platform = LocalPlatformColors.current
    WideButton(text, onClick, modifier, enabled, buttonColors(platform.draftFill, platform.onDraft))
}

/** Marks a draft: lines that run past its corners. It needs [Size.DRAFT_OVERRUN] of free space around it. */
internal fun Modifier.draftFrame(color: Color) = drawWithContent {
    drawContent()
    val past = Size.DRAFT_OVERRUN.dp.toPx()
    val width = Size.DRAFT_STROKE.dp.toPx()
    for (x in listOf(0f, size.width)) drawLine(color, Offset(x, -past), Offset(x, size.height + past), width)
    for (y in listOf(0f, size.height)) drawLine(color, Offset(-past, y), Offset(size.width + past, y), width)
}

/** Tells what just happened with [Notice], from any screen. Outside the platform's screens it tells nobody. */
internal val LocalTell = staticCompositionLocalOf<(String) -> Unit> { {} }

/**
 * A few words about what just happened, such as "Removed Practice year". It is ink, because it is done. It rises above
 * the bar, is read aloud, and leaves by itself. Touches beside it go to the screen below.
 *
 * @param text null while there is nothing to tell.
 */
@Composable
internal fun Notice(text: String?, modifier: Modifier = Modifier, onGone: () -> Unit) {
    // The words it shows while it leaves.
    var last by remember { mutableStateOf(text.orEmpty()) }
    val gone by rememberUpdatedState(onGone)
    val readers = LocalAccessibilityManager.current
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        last = text
        // Longer for someone who has asked Android for more time to read.
        delay(readers?.calculateRecommendedTimeoutMillis(NOTICE_MILLIS, containsText = true) ?: NOTICE_MILLIS)
        gone()
    }
    AnimatedVisibility(
        text != null, modifier,
        enter = slideInVertically(Motion.settle(IntOffset.VisibilityThreshold)) { it } + fadeIn(Motion.move()),
        exit = fadeOut(Motion.move()),
    ) {
        val colors = LocalPlatformColors.current
        Surface(
            Modifier.padding(horizontal = Space.M.dp).semantics { liveRegion = LiveRegionMode.Polite },
            shape = MaterialTheme.shapes.medium, color = colors.ink, contentColor = colors.sheet,
            // One of the two always stands out from the screen behind it, light or dark.
            border = BorderStroke(2.dp, colors.sheet),
        ) {
            Text(
                text ?: last, Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val NOTICE_MILLIS = 4000L

/**
 * Whether "Remove animations" is on in Android, looked at again whenever the person comes back: the setting can change
 * while the platform is open. Then nothing travels or fades, and every screen is there at once.
 */
@Composable
internal fun motionOff(): Boolean {
    val context = LocalContext.current
    fun off() = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    var off by remember { mutableStateOf(off()) }
    LifecycleResumeEffect(context) {
        off = off()
        onPauseOrDispose { }
    }
    return off
}
