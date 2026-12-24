package dev.miniapp.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.miniapp.design.Heading
import dev.miniapp.design.IconAction
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support

/** @param change what happened, in the platform's own words. @param canUndo false once it has been undone. */
data class Notice(val change: String, val from: String, val canUndo: Boolean = true)

/** The main protection for a person's data, because the assistant saves without asking. */
@Composable
fun UndoNotice(notice: Notice, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalPlatformColors.current
    val largeText = LocalDensity.current.fontScale >= LARGE_TEXT
    val words: @Composable () -> Unit = {
        Text(notice.change, style = MaterialTheme.typography.titleSmall)
        Text(notice.from, style = MaterialTheme.typography.bodySmall)
    }
    val undo: @Composable (Modifier) -> Unit = { size ->
        Surface(
            onUndo, size.heightIn(min = 56.dp).semantics { contentDescription = "Undo. ${notice.change}, ${notice.from}" },
            shape = MaterialTheme.shapes.small, color = colors.sheet, contentColor = colors.ink,
        ) {
            Row(Modifier.padding(horizontal = Space.M.dp), Arrangement.spacedBy(Space.S.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_undo), null, Modifier.size(20.dp))
                Text("Undo", style = MaterialTheme.typography.titleSmall)
            }
        }
    }
    Surface(
        modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large, color = colors.ink, contentColor = colors.sheet, border = BorderStroke(2.dp, colors.sheet),
    ) {
        if (largeText) Column(Modifier.padding(Space.M.dp), Arrangement.spacedBy(Space.S.dp)) {
            words()
            if (notice.canUndo) undo(Modifier.fillMaxWidth())
        } else Row(Modifier.heightIn(min = 72.dp).padding(Space.S.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(horizontal = Space.S.dp)) { words() }
            if (notice.canUndo) undo(Modifier.widthIn(min = 96.dp))
        }
    }
}

/** @param settled false while the words are still being heard. */
data class AssistantState(val heard: String, val settled: Boolean, val answer: String? = null, val detail: String? = null, val needsAccess: Boolean = false)

@Composable
fun AssistantPanel(state: AssistantState, onClose: () -> Unit, onSettings: () -> Unit, notice: @Composable ColumnScope.() -> Unit = {}) =
    BottomPanel("Assistant", onClose) {
        val colors = LocalPlatformColors.current
        if (state.settled) Support("“${state.heard}”") else Text(
            buildAnnotatedString {
                if (state.heard.isEmpty()) append("Listening…")
                else withStyle(SpanStyle(colors.onDraft, background = colors.draftFill)) { append(state.heard) }
            },
            Modifier.heightIn(min = 72.dp),
        )
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            if (state.answer != null) Heading(state.answer, Modifier.padding(vertical = Space.M.dp))
            if (state.detail != null) Text(state.detail, Modifier.padding(bottom = Space.L.dp))
        }
        if (state.needsAccess) MainButton("Open its settings", onSettings)
        notice()
    }

data class HistoryEntry(val id: Int, val change: String, val app: String, val by: String, val undone: Boolean = false, val canUndo: Boolean = false)

@Composable
fun HistoryScreen(entries: List<HistoryEntry>, onBack: () -> Unit, onUndo: (Int) -> Unit) = Frame("Recent changes", onBack) {
    Scrolling {
        if (entries.isEmpty()) Text("Nothing yet. What you and the assistant save shows up here.")
        for (entry in entries) {
            Row(Modifier.fillMaxWidth().padding(vertical = Space.M.dp), Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.change, style = MaterialTheme.typography.titleSmall,
                        textDecoration = if (entry.undone) TextDecoration.LineThrough else null,
                    )
                    Support("${entry.app}. ${if (entry.undone) "Undone" else entry.by}")
                }
                if (entry.canUndo) SmallButton("Undo", { onUndo(entry.id) }, "Undo ${entry.change}")
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** The frame around an open mini-app. Everything under the bar belongs to the app. */
@Composable
fun AppScreen(name: String, onBack: () -> Unit, onAccess: () -> Unit, app: @Composable () -> Unit) = Frame(
    name, onBack, actions = { IconAction(R.drawable.ic_access, "Access for $name", onAccess) },
) { Box(Modifier.weight(1f).fillMaxWidth()) { app() } }
