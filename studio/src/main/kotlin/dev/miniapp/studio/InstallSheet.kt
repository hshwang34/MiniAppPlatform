package dev.miniapp.studio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * The platform's own question before an app is installed. It shows only what was read from the signed package,
 * never a word or a picture from the builder's messages. Closing it installs nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InstallSheet(app: CheckedApp, madeElsewhere: Boolean, onInstall: () -> Unit, onClose: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val haptics = LocalHapticFeedback.current
    // A second tap meant for the chat could otherwise land on Install while the sheet slides up.
    var settled by remember(app) { mutableStateOf(false) }
    LaunchedEffect(app) {
        snapshotFlow { sheet.currentValue }.first { it == SheetValue.Expanded }
        delay(300)
        settled = true
    }
    val verb = if (app.isUpdate) "Update" else "Install"
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                Arrangement.spacedBy(12.dp),
            ) {
                Heading("$verb ${app.name}?")
                Support("Version ${app.versionCode}. The platform checked its signature and its contents.")
                if (app.stores.isEmpty()) Text("It keeps nothing on this phone.")
                if (madeElsewhere) Text(
                    "This replaces an app that is already on this phone and wasn't installed from this conversation.",
                )
                // Complete, however long, because the person agrees to all of it.
                PlainList(
                    "It keeps on this phone",
                    app.stores.map { (title, fields) -> "$title: ${fields.joinToString()}" },
                    complete = true,
                )
                PlainList(
                    "The assistant could use, if you allow it",
                    app.tools.map { if (it.changesData) "${it.label} (changes what you saved)" else it.label },
                    complete = true,
                )
                Text(
                    if (app.isUpdate) "What you saved stays. If the app now keeps or does something else, the " +
                        "assistant's access is turned off until you turn it on again."
                    else "The assistant's access starts off.",
                )
            }
            Column(Modifier.padding(bottom = 16.dp), Arrangement.spacedBy(8.dp)) {
                MainButton("$verb ${app.name}", onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onInstall()
                }, enabled = settled)
                QuietButton("Not now", onClose)
            }
        }
    }
}
