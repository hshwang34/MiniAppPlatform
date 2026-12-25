package dev.miniapp.platform.ui

import dev.miniapp.platform.connections.locationLeftover
import dev.miniapp.platform.connections.LocationPermission
import dev.miniapp.core.Manifest
import dev.miniapp.core.InstalledApp
import android.content.Context
import android.widget.Toast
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.visibleText
import dev.miniapp.design.Heading
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Radius
import dev.miniapp.design.Space
import dev.miniapp.design.WideButton
import dev.miniapp.design.buttonColors
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.install.Remover
import dev.miniapp.screens.isShort
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * @property hasIcon whether the person put it on the phone's home screen. Android lets nobody else take it away.
 * @property leftover what stays on the phone and the person may want to take back, such as Android's permission for
 * location when no other app uses it.
 */
data class RemoveQuestion(
    val appId: String, val name: String, val savedItems: Int, val hasIcon: Boolean, val leftover: String? = null,
) {
    val lines: List<String> get() = listOfNotNull(
        when (savedItems) {
            0 -> "Everything saved in it is deleted. It has no items now, and its history goes too."
            1 -> "Everything saved in it is deleted: 1 item and its history."
            else -> "Everything saved in it is deleted: $savedItems items and their history."
        } + " This can't be undone.",
        "If you add it again later, it starts empty.",
        "Its icon on your home screen stops working. You can take it away there.".takeIf { hasIcon },
        leftover,
    )
}

/** Asks before an app is removed. Home and the Access screen each have one. */
@HiltViewModel
class RemoveViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    private val remover: Remover,
    private val location: LocationPermission,
) : PlatformViewModel() {
    val asked = MutableStateFlow<RemoveQuestion?>(null)

    /** The name of an app that was just removed, until the screen has said so. */
    val removed = MutableStateFlow<String?>(null)

    init {
        // The assistant can still save something while the question is open.
        gateway.version.onEach {
            attempt {
                val before = asked.value ?: return@attempt
                // Unless the person has answered by now.
                asked.compareAndSet(before, question(before.appId))
            }
        }.launchIn(viewModelScope)
    }

    fun ask(appId: String) = attempt { asked.value = question(appId) }

    /** Null when the app is gone. */
    private suspend fun question(appId: String): RemoveQuestion? {
        val board = gateway.board()
        val one = board.find { it.app.appId == appId } ?: return null
        fun manifest(app: InstalledApp) = try {
            Manifest.parse(app.manifestText, gateway.catalog)
        } catch (_: Exception) {
            null
        }
        val leftover = locationLeftover(
            manifest(one.app), board.filter { it.app.appId != appId }.map { manifest(it.app) }, gateway.catalog, location.granted,
        )
        return RemoveQuestion(appId, visibleText(one.app.name), one.savedItems, Shortcuts.isPinned(context, appId), leftover)
    }

    fun leave() {
        asked.value = null
    }

    fun remove() {
        // Taken away first, so a second tap finds nothing to remove.
        val app = asked.value ?: return
        asked.value = null
        attempt {
            remover.remove(app.appId)
            removed.value = app.name
        }
    }
}

/** Shows the question while there is one. [onRemoved] is called once the app is gone. */
@Composable
internal fun Removing(model: RemoveViewModel, onRemoved: () -> Unit) {
    val asked by model.asked.collectAsStateWithLifecycle()
    val removed by model.removed.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val then by rememberUpdatedState(onRemoved)
    LaunchedEffect(removed) {
        val name = removed ?: return@LaunchedEffect
        model.removed.value = null
        // Android reads it aloud, and it stays while the screen changes.
        Toast.makeText(context, "$name was removed", Toast.LENGTH_LONG).show()
        then()
    }
    asked?.let { RemoveSheet(it, model::remove, model::leave) }
}

/** Closing it in any way other than its remove button keeps the app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemoveSheet(question: RemoveQuestion, onRemove: () -> Unit, onKeep: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val haptics = LocalHapticFeedback.current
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
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(Space.S.dp)) {
                Heading("Remove ${question.name}?")
                for (line in question.lines) Text(line)
            }
            val remove = @Composable { modifier: Modifier ->
                RemoveButton("Remove ${question.name}", {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onRemove()
                }, modifier, settled)
            }
            if (isShort()) Row(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                QuietButton("Keep it", onKeep, Modifier.weight(1f))
                remove(Modifier.weight(1f))
            } else Column(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                remove(Modifier)
                QuietButton("Keep it", onKeep)
            }
        }
    }
}

/** The only button in the color for deleting for good. */
@Composable
private fun RemoveButton(text: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean) =
    WideButton(text, onClick, modifier, enabled, buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError))

private const val SETTLE_MILLIS = 300L
