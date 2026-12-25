package dev.miniapp.platform.ui

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Answer
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Radius
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.connections.PlatformAsker
import dev.miniapp.platform.connections.QuestionWords
import dev.miniapp.platform.connections.TouchGuard
import dev.miniapp.platform.connections.LocationPermission
import dev.miniapp.platform.notify.NotificationPermission
import dev.miniapp.screens.isShort
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@HiltViewModel
class AskingViewModel @Inject constructor(
    val asker: PlatformAsker, val permission: NotificationPermission, val location: LocationPermission,
) : ViewModel()

/**
 * Shows the platform's question while one is open, over whatever screen is there, and Android's own question about
 * notifications when a mini-app first schedules one, or about approximate location after the person allowed an app
 * to use it.
 */
@Composable
internal fun Asking(model: AskingViewModel = hiltViewModel()) {
    val open by model.asker.open.collectAsStateWithLifecycle()
    open?.let { asked ->
        // A new sheet for each question, so that nothing of the one before is left: no tick, and no settled touch.
        key(asked) { QuestionSheet(asked.words, asked::answer, asked::close) }
    }
    val wanted by model.permission.asking.collectAsStateWithLifecycle()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.permission.asking.value?.complete(granted)
    }
    LaunchedEffect(wanted) { if (wanted != null) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    val where by model.location.asking.collectAsStateWithLifecycle()
    val askWhere = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.location.asking.value?.complete(granted)
    }
    // Approximate only. The precise permission is not declared, so Android can't offer it either.
    LaunchedEffect(where) { if (where != null) askWhere.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
}

/**
 * One question about a block or an address. Every word is the platform's, except the app's name and its reason.
 *
 * A yes here lets data leave the phone or be read, so the sheet guards against a yes that nobody meant:
 * - A touch that began before the sheet was fully shown and in front for a moment is ignored whole. It was aimed at
 *   the app below.
 * - Neither a button nor the sheet's handle takes keyboard focus, and Enter, Space and the center key do nothing, so
 *   a key that was held or sent answers nothing and closes nothing.
 * - A touch that passed through another app's window is dropped, and such windows are hidden while the sheet is open.
 * - Back, a swipe down and a tap beside the sheet all mean [onClose], which allows nothing.
 *
 * @param guard decides which touches count. Tests give their own clock.
 * @param keys the two defenses against keys. Only a test leaves one out, to see that the other holds without it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuestionSheet(
    words: QuestionWords,
    onAnswer: (Answer) -> Unit,
    onClose: () -> Unit,
    guard: TouchGuard = remember { TouchGuard(now = SystemClock::uptimeMillis) },
    keys: KeyDefenses = KeyDefenses.BOTH,
) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val haptics = LocalHapticFeedback.current
    // Nothing may be drawn over the question or its buttons by another app. Counted, because the screen below
    // may need the same, and must keep it when this sheet goes.
    GuardedFromOverlays()
    var settled by remember { mutableStateOf(false) }
    var inFront by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { sheet.currentValue == SheetValue.Expanded && inFront }.collectLatest { ready ->
            settled = false
            guard.shown(ready)
            if (ready) {
                delay(TouchGuard.SETTLE_MILLIS)
                settled = true
            }
        }
    }
    var ticked by remember { mutableStateOf(words.ticks.map { it.name }.toSet()) }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = Radius.SHEET.dp, topEnd = Radius.SHEET.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        // See [SheetHandle].
        dragHandle = null,
    ) {
        val focused = LocalWindowInfo.current.isWindowFocused
        SideEffect { inFront = focused }
        // Android then drops every touch that came through a window of another app lying over this one.
        DropObscuredTouches()
        SheetHandle()
        Column(
            Modifier.testTag("question").guarded(guard).onPreviewKeyEvent { keys.filtered && it.key in PRESSING }
                .padding(horizontal = Space.L.dp),
            Arrangement.spacedBy(Space.L.dp),
        ) {
            // With large text the words scroll, and the buttons stay in reach.
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
                Heading(words.title)
                for (address in words.addresses) Text(address, fontFamily = FontFamily.Monospace)
                for (tick in words.ticks) Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).focusProperties { canFocus = !keys.noFocus }
                        .toggleable(tick.name in ticked, enabled = settled, role = Role.Checkbox) { on ->
                            ticked = if (on) ticked + tick.name else ticked - tick.name
                        },
                    Arrangement.spacedBy(Space.M.dp), Alignment.CenterVertically,
                ) {
                    Checkbox(tick.name in ticked, onCheckedChange = null)
                    Text(tick.title)
                }
                for (line in words.lines) Text(line)
                words.reason?.let {
                    Support("The app says:")
                    Text("“$it”")
                }
            }
            val allow = {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onAnswer(Answer(allowed = true, operations = ticked.takeIf { words.ticks.isNotEmpty() }))
            }
            // Nothing can be allowed with every box empty. "Not now" says that.
            val canAllow = settled && (words.ticks.isEmpty() || ticked.isNotEmpty())
            val unfocused = Modifier.focusProperties { canFocus = !keys.noFocus }
            val yes = @Composable { modifier: Modifier ->
                if (words.noIsMain) QuietButton(words.yes, allow, modifier.then(unfocused), canAllow)
                else MainButton(words.yes, allow, modifier.then(unfocused), canAllow)
            }
            val no = @Composable { modifier: Modifier ->
                if (words.noIsMain) MainButton(words.no, onClose, modifier.then(unfocused), settled)
                else QuietButton(words.no, onClose, modifier.then(unfocused), settled)
            }
            // The main button is the upper one, or the one at the end of the row on a phone on its side.
            if (isShort()) Row(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                if (words.noIsMain) {
                    yes(Modifier.weight(1f))
                    no(Modifier.weight(1f))
                } else {
                    no(Modifier.weight(1f))
                    yes(Modifier.weight(1f))
                }
            } else Column(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                if (words.noIsMain) {
                    no(Modifier)
                    yes(Modifier)
                } else {
                    yes(Modifier)
                    no(Modifier)
                }
            }
        }
    }
}

/**
 * Lets a touch through to what is inside only if [guard] accepts the moment its first finger went down. A touch that
 * is refused is taken whole, to its end, so that lifting the finger later does not count as a tap either.
 */
private fun Modifier.guarded(guard: TouchGuard) = pointerInput(guard) {
    awaitPointerEventScope {
        var refused = false
        while (true) {
            // Before the buttons see it.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val downs = event.changes.filter { it.changedToDown() }
            if (downs.isNotEmpty() && event.changes.none { it.previousPressed }) {
                refused = !guard.accepts(downs.minOf { it.uptimeMillis })
            }
            if (refused) event.changes.forEach { it.consume() }
        }
    }
}

/**
 * What keeps a key from answering.
 *
 * @property noFocus nothing in the question takes the keyboard's focus, so there is nothing for a key to press.
 * @property filtered the keys that press are taken away before anything in the question sees them.
 */
internal enum class KeyDefenses(val noFocus: Boolean, val filtered: Boolean) {
    BOTH(true, true),

    /** For tests only. */
    ONLY_NO_FOCUS(true, false),

    /** For tests only. */
    ONLY_FILTERED(false, true),

    /** For tests only: the control, in which a key does answer. */
    NEITHER(false, false),
}

/** The keys that press whatever has the focus. */
private val PRESSING = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)
