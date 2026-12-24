package dev.miniapp.platform.install

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.miniapp.core.DataType
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.visibleText
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Radius
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.screens.toolWords
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Shows only what was read from the signed package, never a word that Studio sent. Closing it installs nothing.
 *
 * @param from where the package comes from, in the platform's own words.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InstallSheet(plan: InstallPlan, from: String, onInstall: () -> Unit, onClose: () -> Unit) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val haptics = LocalHapticFeedback.current
    // A second tap meant for Studio could otherwise land on Install while the sheet slides up.
    var settled by remember(plan) { mutableStateOf(false) }
    var inFront by remember { mutableStateOf(false) }
    val scroll = remember(plan) { ScrollState(0) }
    var seenAll by remember(plan) { mutableStateOf(false) }
    LaunchedEffect(plan) {
        launch {
            snapshotFlow { sheet.currentValue == SheetValue.Expanded && inFront }.collectLatest { ready ->
                settled = false
                if (ready) {
                    delay(SETTLE_MILLIS)
                    settled = true
                }
            }
        }
        snapshotFlow { settled }.first { it }
        snapshotFlow { scroll.canScrollForward }.first { !it }
        seenAll = true
    }
    val name = visibleText(plan.pkg.manifest.name)
    val verb = if (plan.replaces == null) "Install" else "Update"
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = Radius.SHEET.dp, topEnd = Radius.SHEET.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        val focused = LocalWindowInfo.current.isWindowFocused
        SideEffect { inFront = focused }
        Column(Modifier.padding(horizontal = Space.L.dp), Arrangement.spacedBy(Space.M.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll).testTag("package"),
                Arrangement.spacedBy(Space.L.dp),
            ) { Contents(plan, from, name, verb) }
            if (settled && !seenAll) Support("Scroll to the end, then tap $verb.")
            Column(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                MainButton("$verb $name", onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onInstall()
                }, enabled = settled && seenAll)
                QuietButton("Don't ${verb.lowercase()}", onClose)
            }
        }
    }
}

/** Complete, however long, because the person agrees to all of it. */
@Composable
private fun Contents(plan: InstallPlan, from: String, name: String, verb: String) {
    val manifest = plan.pkg.manifest
    val version = visibleText(manifest.version)
    Column {
        Heading("$verb $name?")
        Support(
            when (val old = plan.replaces) {
                null -> "New app from $from. Version $version."
                else -> "From version ${visibleText(old.version)} to $version. What you saved stays."
            },
        )
    }
    if (plan.turnsAccessOff) Part("The assistant's access will be turned off") {
        Text("This version asks for something different. You can turn access on again after the update.")
    }
    Part("What $name can use") {
        if (manifest.access.isEmpty()) Text("Nothing on this phone.")
        for (request in manifest.access) {
            Text("Its own saved data. The developer says: ${visibleText(request.reason)}")
        }
        Support("It can't use the internet, your files or other mini-apps.")
    }
    if (manifest.dataTypes.isNotEmpty()) Part("What it saves on this phone") {
        for (type in manifest.dataTypes) {
            Text(visibleText("${type.title}: ${type.fieldTitles().joinToString()}"))
        }
    }
    if (manifest.offeredTools.isNotEmpty()) Part("What the assistant could do, if you allow it") {
        // The app's own tools first. The platform's basic ones are the same for every app.
        for (tool in manifest.offeredTools.sortedBy { it.provider != ToolProvider.APP }) {
            Text(visibleText(toolWords(tool.label)) + if (tool.readOnly) "" else " (changes what you saved)")
        }
        if (plan.replaces == null) Support("The assistant's access starts off.")
    }
}

@Composable
private fun Part(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(Space.XS.dp)) {
    Heading(title, style = MaterialTheme.typography.titleSmall)
    content()
}

private fun DataType.fieldTitles(): List<String> = (schema["properties"] as? JsonObject).orEmpty()
    .map { (key, field) -> ((field as? JsonObject)?.get("title") as? JsonPrimitive)?.content ?: key }

private const val SETTLE_MILLIS = 300L
