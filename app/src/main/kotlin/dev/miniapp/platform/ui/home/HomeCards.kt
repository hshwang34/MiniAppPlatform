package dev.miniapp.platform.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.miniapp.core.inOneLine
import dev.miniapp.design.Heading
import dev.miniapp.design.Motion
import dev.miniapp.design.Panel
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.ui.motionOff
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.Tool

/**
 * Without this, nobody would know that the assistant can use the app, and that it may not yet.
 *
 * @param name of the app, and how many more there are. Null when there is no new app to tell about.
 * @param updated true for an app that is not new: an update turned the access off that the assistant had.
 */
@Composable
internal fun NewAppCard(name: String?, updated: Boolean, onAccess: () -> Unit, onSetUp: () -> Unit, onClose: () -> Unit) {
    // What it shows while it leaves.
    var last by remember { mutableStateOf(name.orEmpty()) }
    var wasUpdated by remember { mutableStateOf(updated) }
    if (name != null) { last = name; wasUpdated = updated }
    val card = @Composable {
        Panel(Modifier.padding(bottom = Space.XL.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.M.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (wasUpdated) "The update turned off the assistant's access to $last." else "The assistant can't use $last until you allow it.",
                    Modifier.weight(1f),
                )
                Tool(dev.miniapp.screens.R.drawable.ic_close, "Close", onClose)
            }
            FlowRow(Modifier.padding(top = Space.S.dp), Arrangement.spacedBy(Space.S.dp), Arrangement.spacedBy(Space.S.dp)) {
                SmallButton("Choose access", onAccess)
                // Someone whose assistant had access has set it up already.
                if (!wasUpdated) SmallButton("Set up the assistant", onSetUp)
            }
        }
    }
    // With animations turned off it is there or gone in the same frame as the tiles below it, so they are never seen
    // in another place first.
    if (motionOff()) {
        if (name != null) card()
    } else AnimatedVisibility(
        name != null,
        enter = expandVertically(Motion.settle(IntSize.VisibilityThreshold)) + fadeIn(Motion.move()),
        // Its room is given up at once, and it fades where it stood. The tiles glide up by themselves, so they are
        // moved once, and not a second time by a card that shrinks slowly.
        exit = shrinkVertically(snap(), clip = false) + fadeOut(Motion.tap()),
    ) { card() }
}

/** One message for all apps. It says what the person agrees to now, because that is not what they agreed to before. */
@Composable
internal fun ChangesOffCard(names: List<String>, onAnswer: (Boolean) -> Unit) = Panel {
    Heading("The assistant can't make changes now", style = MaterialTheme.typography.titleMedium)
    Text(
        "It now saves at once, deletions too, and you can undo it. " +
            "Changes stay off in ${names.inOneLine()} until you allow them.",
        Modifier.padding(vertical = Space.S.dp),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.S.dp), verticalArrangement = Arrangement.spacedBy(Space.S.dp)) {
        SmallButton("Allow changes", { onAnswer(true) })
        SmallButton("Keep off", { onAnswer(false) })
    }
    Support("Or choose for each app in Access.", Modifier.padding(top = Space.S.dp))
}
