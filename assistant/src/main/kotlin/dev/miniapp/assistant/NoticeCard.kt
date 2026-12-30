package dev.miniapp.assistant

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Motion

/** What the person can do with the notice. */
internal interface NoticeActions {
    fun undo()
    fun dismiss()
    fun hold(yes: Boolean)
    fun openHistory()
}

/**
 * The undo notice: ink with a ring in the opposite tone, so that one of the two stands out from any app behind it.
 * Not red, also for a deletion, because the words say it. See docs/design.
 */
@Composable
internal fun NoticeCard(notice: Notice, actions: NoticeActions, modifier: Modifier = Modifier) {
    val view = LocalView.current
    LaunchedEffect(notice) {
        view.performHapticFeedback(
            if (notice.kind == Notice.Kind.NOT_UNDONE) HapticFeedbackConstants.REJECT
            else HapticFeedbackConstants.CONFIRM,
        )
    }
    // A new notice starts in its place, also if the one before was swiped away.
    key(notice) {
        // Compose skips the movement when the phone's animations are turned off.
        val below = remember { Animatable(1f) }
        LaunchedEffect(Unit) { below.animateTo(0f, Motion.move()) }
        val swipe = rememberSwipeToDismissBoxState()
        LaunchedEffect(swipe.currentValue) {
            if (swipe.currentValue != SwipeToDismissBoxValue.Settled) actions.dismiss()
        }
        SwipeToDismissBox(
            swipe,
            backgroundContent = {},
            modifier.graphicsLayer {
                translationY = size.height / 2 * below.value
                alpha = 1f - below.value
            }.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
                    actions.hold(true)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                    actions.hold(false)
                }
            },
        ) { Content(notice, actions) }
    }
}

@Composable
private fun Content(notice: Notice, actions: NoticeActions) {
    val ink = MaterialTheme.colorScheme.inverseSurface
    val sheet = MaterialTheme.colorScheme.inverseOnSurface
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    val frame = Modifier.fillMaxWidth()
        .border(2.dp, sheet, RoundedCornerShape(22.dp)).padding(2.dp)
        .background(ink, RoundedCornerShape(20.dp))
        .semantics {
            dismiss("Close") {
                actions.dismiss()
                true
            }
        }
        .padding(if (large) 14.dp else 8.dp)
    val words: @Composable (Modifier) -> Unit = { modifier ->
        // Read aloud when it comes and when its words change.
        Column(modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(
                notice.title,
                color = sheet,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(notice.place, color = sheet, style = MaterialTheme.typography.bodyMedium)
        }
    }
    val button: @Composable (Modifier) -> Unit = { modifier ->
        when {
            notice.undoes != null ->
                NoticeButton("Undo", "Undo. ${notice.title}, ${notice.place}", modifier, actions::undo)
            notice.kind == Notice.Kind.NOT_UNDONE ->
                NoticeButton("Activity", "Open Activity in MiniApps", modifier, actions::openHistory)
        }
    }
    if (large) {
        Column(frame, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            words(Modifier)
            button(Modifier.fillMaxWidth())
        }
    } else {
        Row(frame, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            words(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 6.dp))
            button(Modifier.widthIn(min = 96.dp))
        }
    }
}

@Composable
private fun NoticeButton(text: String, description: String, modifier: Modifier, onClick: () -> Unit) = Button(
    onClick,
    modifier.heightIn(min = 56.dp).semantics { contentDescription = description },
    shape = RoundedCornerShape(14.dp),
    colors = ButtonDefaults.buttonColors(
        MaterialTheme.colorScheme.inverseOnSurface,
        MaterialTheme.colorScheme.inverseSurface,
    ),
) { Text(text) }

/** From here on the button goes below the words, which are never cut short. */
private const val LARGE_TEXT = 1.5f
