package dev.miniapp.platform.ui.question

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.design.Heading
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Radius
import dev.miniapp.design.Space
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors
import dev.miniapp.design.rememberHaptics
import dev.miniapp.platform.ui.LocalTell
import dev.miniapp.screens.Tool
import dev.miniapp.screens.isShort
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Shows the question while there is one. [onRemoved] is called once the app is gone. */
@Composable
internal fun Removing(model: RemoveViewModel, onRemoved: () -> Unit) {
    val asked by model.asked.collectAsStateWithLifecycle()
    val removed by model.removed.collectAsStateWithLifecycle()
    val tell = LocalTell.current
    val then by rememberUpdatedState(onRemoved)
    LaunchedEffect(removed) {
        val name = removed ?: return@LaunchedEffect
        model.told()
        // Told above the bar, and read aloud. It stays while the screen changes.
        tell("Removed $name")
        then()
    }
    asked?.let { RemoveSheet(it, model::remove, model::leave) }
}

/** Closing it in any way other than its remove button keeps the app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemoveSheet(question: RemoveQuestion, onRemove: () -> Unit, onKeep: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val haptics = rememberHaptics()
    // Nothing may be drawn over the question or its buttons by another app.
    GuardedFromOverlays()
    // A second tap on what opened this could otherwise land on the remove button while the sheet slides up.
    var settled by remember { mutableStateOf(false) }
    var inFront by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { sheet.currentValue == SheetValue.Expanded && inFront }.collectLatest { ready ->
            settled = false
            if (ready) {
                delay(SETTLE_MILLIS)
                settled = true
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onKeep,
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = Radius.SHEET.dp, topEnd = Radius.SHEET.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        // See [SheetHandle].
        dragHandle = null,
    ) {
        val focused = LocalWindowInfo.current.isWindowFocused
        SideEffect { inFront = focused }
        SheetHandle()
        // The sheet has a window of its own.
        DropObscuredTouches()
        Column(Modifier.testTag("remove").padding(horizontal = Space.L.dp), Arrangement.spacedBy(Space.L.dp)) {
            // With large text the words scroll, and the buttons stay in reach.
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(Space.S.dp),
            ) {
                // As every sheet that asks: the question, and a way out beside it.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading("Remove ${question.name}?", Modifier.weight(1f), MaterialTheme.typography.titleMedium)
                    Tool(dev.miniapp.screens.R.drawable.ic_close, "Close", onKeep)
                }
                for (line in question.lines) Text(line)
            }
            val remove = @Composable { modifier: Modifier ->
                // The title names the app.
                RemoveButton("Remove", {
                    haptics.confirm()
                    onRemove()
                }, modifier, settled)
            }
            if (isShort()) Row(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                QuietButton("Keep", onKeep, Modifier.weight(1f))
                remove(Modifier.weight(1f))
            } else Column(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                remove(Modifier)
                QuietButton("Keep", onKeep)
            }
        }
    }
}

/** The only button in the color for deleting for good. */
@Composable
private fun RemoveButton(text: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean) = WideButton(
    text,
    onClick,
    modifier,
    enabled,
    buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
)

private const val SETTLE_MILLIS = 300L
