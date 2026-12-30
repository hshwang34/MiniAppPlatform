package dev.miniapp.platform.ui.question

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import dev.miniapp.core.ChangeKind
import dev.miniapp.core.ChangePreview
import dev.miniapp.core.PendingChange
import dev.miniapp.core.PreviewValue
import dev.miniapp.core.Tool
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.UsedTool
import dev.miniapp.core.ValueKind
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.platform.ui.ApproveButton
import dev.miniapp.screens.draftFrame
import dev.miniapp.design.Radius
import dev.miniapp.design.Size
import dev.miniapp.design.Space
import dev.miniapp.design.rememberHaptics
import dev.miniapp.design.Support
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The platform's words for one decision. The question, both buttons and the result always match. */
internal class ChangeWords(change: PendingChange) {
    private val count = change.preview.size
    private val kind = change.preview.map { it.kind }.distinct().singleOrNull()
    private val place = when (kind) {
        ChangeKind.CREATE -> "to"
        ChangeKind.UPDATE -> "in"
        ChangeKind.DELETE -> "from"
        null -> "to"
    } + " ${change.appName}"

    /** For example "Add". Changes of different kinds are saved together. */
    val verb = kind?.verb(future = true) ?: "Save"
    private val several = if (kind == null) "$count changes" else "$count items"

    val question = if (count == 1) "$verb this $place?" else "$verb $several $place?"
    val approve = if (count == 1) "$verb $place" else "$verb $several $place"
    val decline = "Don't ${verb.lowercase()}"
    val done = "${kind?.verb(future = false) ?: "Saved"} $place. You can undo this in Activity."
    val declined = "Not ${(kind?.verb(future = false) ?: "Saved").lowercase()}. Nothing was saved."
}

/**
 * Asks about a waiting change. Closing this in any way other than the approve button declines it.
 *
 * The buttons and the count always stay in view, whatever the text size. With less room, the other
 * texts move into the part that scrolls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConfirmSheet(change: PendingChange, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val words = remember(change) { ChangeWords(change) }
    var timeLeft by remember(change) { mutableStateOf(timeLeft(change)) }
    // A second tap meant for Run could otherwise land on the approve button while the sheet slides up.
    var settled by remember(change) { mutableStateOf(false) }
    // A tap meant for something that still lies over the sheet could land here as that leaves.
    var inFront by remember { mutableStateOf(false) }
    val list = remember(change) { LazyListState() }
    var seenAll by remember(change) { mutableStateOf(false) }
    // A sliver of a list can be at its end without anyone having read it.
    val enoughToRead = with(LocalDensity.current) { 96.dp.roundToPx() }
    LaunchedEffect(change, enoughToRead) {
        launch {
            snapshotFlow { sheet.currentValue == SheetValue.Expanded && inFront }.collectLatest { ready ->
                settled = false
                if (ready) {
                    delay(SETTLE_MILLIS)
                    settled = true
                }
            }
        }
        launch {
            snapshotFlow { settled }.first { it }
            // Nothing can be approved that was never on screen.
            snapshotFlow {
                val shown = list.layoutInfo
                shown.totalItemsCount > 0 && shown.viewportSize.height >= enoughToRead && !list.canScrollForward
            }.first { it }
            seenAll = true
        }
        while (timeLeft != null) {
            delay(250)
            timeLeft = timeLeft(change)
        }
    }
    // Felt once, when it turns out that nothing can be saved.
    val haptics = rememberHaptics()
    val over = timeLeft == null || change.conflict != null
    LaunchedEffect(over) { if (over) haptics.reject() }
    // A yes here saves a change, so no other app may draw over it or pass a touch through its own window.
    GuardedFromOverlays()
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = Radius.SHEET.dp, topEnd = Radius.SHEET.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        // See [SheetHandle].
        dragHandle = null,
    ) {
        val focused = LocalWindowInfo.current.isWindowFocused
        SideEffect { inFront = focused }
        // The sheet has a window of its own.
        DropObscuredTouches()
        SheetHandle()
        BoxWithConstraints(Modifier.padding(horizontal = Space.L.dp)) {
            // How much text fits, whatever makes it little: a small screen, landscape or large text.
            val room = maxHeight / LocalDensity.current.fontScale
            val titlePinned = room >= 440.dp
            val notePinned = room >= 240.dp || timeLeft == null || change.conflict != null
            Column(verticalArrangement = Arrangement.spacedBy(Space.M.dp)) {
                if (titlePinned) Title(words, change)
                LazyColumn(
                    Modifier.weight(1f, fill = false)
                        .padding(Size.DRAFT_OVERRUN.dp)
                        .draftFrame()
                        .testTag("changes"),
                    state = list,
                    contentPadding = PaddingValues(Space.M.dp),
                    verticalArrangement = Arrangement.spacedBy(Space.L.dp),
                ) {
                    if (!titlePinned) item { Title(words, change) }
                    if (!notePinned) item { Note(words, change.conflict, timeLeft, waitsForScroll = false) }
                    // Deletions come first, because they matter most.
                    for (item in change.preview.sortedBy { it.kind != ChangeKind.DELETE }) changePreview(item)
                }
                Text(summary(change), style = MaterialTheme.typography.titleSmall)
                if (notePinned) Note(words, change.conflict, timeLeft, waitsForScroll = settled && !seenAll)
                if (timeLeft == null || change.conflict != null) {
                    MainButton("Close", onCancel, Modifier.padding(bottom = Space.L.dp))
                } else {
                    val sideBySide = this@BoxWithConstraints.maxWidth >= 560.dp
                    Buttons(words, sideBySide, ready = settled && seenAll, onConfirm, onCancel)
                }
            }
        }
    }
}

@Composable
private fun Title(words: ChangeWords, change: PendingChange) = Column {
    Heading(words.question)
    Support(change.tool.describe(change.appName))
}

@Composable
private fun Note(words: ChangeWords, conflict: String?, timeLeft: String?, waitsForScroll: Boolean) = when {
    conflict != null -> Text("$conflict This can't be saved.")
    timeLeft == null -> Text(
        "This change expired. Nothing was saved.",
        // The one moment that a screen reader should speak up about.
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    waitsForScroll -> Support(
        "Scroll to the end, then tap ${words.verb}. Nothing is saved yet. This expires in $timeLeft.",
    )
    else -> Support("Nothing is saved until you tap ${words.verb}. This expires in $timeLeft.")
}

@Composable
private fun Buttons(
    words: ChangeWords,
    sideBySide: Boolean,
    ready: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val haptics = rememberHaptics()
    val approve = {
        haptics.confirm()
        onConfirm()
    }
    val bottom = Modifier.padding(bottom = Space.L.dp)
    if (sideBySide) Row(bottom, Arrangement.spacedBy(Space.S.dp)) {
        QuietButton(words.decline, onCancel, Modifier.weight(1f))
        ApproveButton(words.approve, approve, Modifier.weight(1f), enabled = ready)
    } else Column(bottom, Arrangement.spacedBy(Space.S.dp)) {
        ApproveButton(words.approve, approve, enabled = ready)
        QuietButton(words.decline, onCancel)
    }
}

private const val SETTLE_MILLIS = 300L

/** Always visible beside the buttons, and written by the platform, for example "3 changes: 2 deleted, 1 added". */
private fun summary(change: PendingChange): String {
    val counts = change.preview.groupingBy { it.kind }.eachCount()
    val parts = listOf(ChangeKind.DELETE to "deleted", ChangeKind.UPDATE to "changed", ChangeKind.CREATE to "added")
        .mapNotNull { (kind, word) -> counts[kind]?.let { "$it $word" } }
    val total = change.preview.size
    return "$total ${if (total == 1) "change" else "changes"}: ${parts.joinToString()}"
}

/** Null once the change has expired. Changes every ten seconds, and every second only at the end. */
private fun timeLeft(change: PendingChange): String? {
    val seconds = (change.expiresAt - SystemClock.elapsedRealtime() + 999) / 1000
    return when {
        seconds <= 0 -> null
        seconds == 1L -> "1 second"
        seconds <= 10 -> "$seconds seconds"
        else -> "about ${(seconds + 9) / 10 * 10} seconds"
    }
}

/**
 * Each field stands apart, and names and values each get their own outlined box, so no text can look
 * like another field. Hidden characters are already marked, see [ChangePreview].
 */
private fun LazyListScope.changePreview(change: ChangePreview) {
    item {
        Heading(change.kind.verb(future = true) + " " + change.typeTitle, style = MaterialTheme.typography.titleSmall)
    }
    items(change.fields) { field ->
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(Space.M.dp),
            verticalArrangement = Arrangement.spacedBy(Space.S.dp),
        ) {
            Labelled("Field", field.name)
            when {
                change.kind == ChangeKind.CREATE -> PreviewText("Value", field.after)
                change.kind == ChangeKind.DELETE -> PreviewText("Value", field.before)
                !field.changed -> PreviewText("Not changed", field.after)
                else -> {
                    PreviewText("Before", field.before)
                    PreviewText("After", field.after)
                }
            }
        }
    }
}

@Composable
private fun PreviewText(label: String, value: PreviewValue?) {
    val kind = when (value?.kind) {
        null -> "missing"
        ValueKind.TEXT -> "text"
        ValueKind.NUMBER -> "number"
        ValueKind.YES_OR_NO -> "yes or no"
        ValueKind.LIST -> "list"
        ValueKind.GROUP -> "group"
        ValueKind.NOTHING -> "nothing"
    }
    Labelled("$label ($kind)", value?.text.orEmpty())
}

@Composable
internal fun Labelled(label: String, text: String) {
    // Read out together, so that it is clear which value belongs to which label.
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Support(label)
        Text(
            text,
            Modifier.fillMaxWidth().clipToBounds()
                .border(1.dp, MaterialTheme.colorScheme.outline).padding(Space.S.dp),
            // Right-to-left text reads correctly, and only inside its own box.
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
        )
    }
}

/** Who provides the tool comes first, because the rest of an app's tool title is the app's own text. */
fun UsedTool.describe(appName: String) = when (provider) {
    ToolProvider.PLATFORM -> "Basic tool: $label"
    ToolProvider.APP -> "Tool from $appName: $label"
    null -> "Tool: $label" // Saved before the platform kept track of this.
}

fun ChangeKind.verb(future: Boolean) = when (this) {
    ChangeKind.CREATE -> if (future) "Add" else "Added"
    ChangeKind.UPDATE -> if (future) "Change" else "Changed"
    ChangeKind.DELETE -> if (future) "Delete" else "Deleted"
}
