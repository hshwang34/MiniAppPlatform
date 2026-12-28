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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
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
            if (state.answer != null) Heading(state.answer, Modifier.padding(top = Space.M.dp, bottom = Space.L.dp), MaterialTheme.typography.headlineLarge)
            if (state.detail != null) Text(state.detail, Modifier.padding(bottom = Space.L.dp))
        }
        if (state.needsAccess) MainButton("Choose access", onSettings)
        notice()
    }

data class HistoryEntry(val id: Int, val change: String, val app: String, val by: String, val undone: Boolean = false, val canUndo: Boolean = false)

@Composable
fun HistoryScreen(entries: List<HistoryEntry>, onBack: () -> Unit, onUndo: (Int) -> Unit) = Frame("Activity", onBack) {
    Scrolling {
        if (entries.isEmpty()) Text("Nothing yet. What you and the assistant save shows up here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (entries.isNotEmpty()) Rows(entries.toList()) { entry ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.change, style = MaterialTheme.typography.titleSmall,
                        textDecoration = if (entry.undone) TextDecoration.LineThrough else null,
                    )
                    Support("${entry.app}. ${if (entry.undone) "Undone" else entry.by}")
                }
                if (entry.canUndo) SmallButton("Undo", { onUndo(entry.id) }, "Undo ${entry.change}")
            }
        }
    }
}

/**
 * The frame around an open mini-app. Everything under the bar belongs to the app.
 *
 * @param below the color the app's page ends in. It goes on under the phone's gesture area, so the page reaches the
 * edge of the screen while nothing of it lies where it can't be tapped.
 * @param grown how far the screen has grown out of its tile, from 0 to 1. At 0 the app starts at the very top, where
 * the tile has its picture, and the bar is above the edge. The bar comes down as the screen grows.
 */
@Composable
fun AppScreen(name: String, onBack: () -> Unit, onAccess: () -> Unit, below: Color = Color.Unspecified, grown: () -> Float = { 1f }, app: @Composable () -> Unit) {
    var whole by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var part by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // How far below the top the app begins.
    var top by remember { mutableFloatStateOf(0f) }
    fun measure() {
        val all = whole?.takeIf { it.isAttached } ?: return
        part?.takeIf { it.isAttached }?.let { top = all.localPositionOf(it, Offset.Zero).y }
    }
    // What the bar leaves open at the lower edge on the way has the color that the page ends in.
    Box(Modifier.fillMaxSize().background(if (below.isSpecified) below else MaterialTheme.colorScheme.background).graphicsLayer { translationY = -top * (1f - grown()) }) {
        Box(Modifier.onPlaced { whole = it; measure() }) {
            Frame(name, onBack, actions = { Tool(R.drawable.ic_access, "Access for $name", onAccess) }, below = below) {
                Box(Modifier.weight(1f).fillMaxWidth().onPlaced { part = it; measure() }) { app() }
            }
        }
    }
}
