package dev.miniapp.platform.install

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.isShort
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
            val install = @Composable { modifier: Modifier ->
                MainButton("$verb $name", onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    onInstall()
                }, modifier, enabled = settled && seenAll)
            }
            // On a phone on its side, the buttons beside each other leave more room for what there is to read.
            if (isShort()) Row(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                QuietButton("Don't ${verb.lowercase()}", onClose, Modifier.weight(1f))
                install(Modifier.weight(1f))
            } else Column(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                install(Modifier)
                QuietButton("Don't ${verb.lowercase()}", onClose)
            }
        }
    }
}

/** Everything the person agrees to. Only a long list of tools starts as a summary, with the whole list one tap away. */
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
    // The app's own tools first. The platform's basic ones are the same for every app.
    val tools = manifest.offeredTools.sortedBy { it.provider != ToolProvider.APP }.map { visibleText(toolWords(it.label)) to !it.readOnly }
    if (tools.isNotEmpty()) Part("What the assistant could do, if you allow it") {
        val short = remember(plan) { toolSummary(tools) }
        var all by rememberSaveable(plan.pkg.revision) { mutableStateOf(false) }
        if (short != null && !all) {
            Text(short)
            SmallButton("Show all ${tools.size}", { all = true })
        } else for ((title, changes) in tools) Text(title + if (changes) " (changes what you saved)" else "")
        if (plan.replaces == null) Support("The assistant's access starts off.")
    }
}

/**
 * A few of many tools, and always how many of all of them change something. Null if there are so few that the list
 * itself is short.
 *
 * @param tools the title of each one, and whether it changes what was saved.
 */
internal fun toolSummary(tools: List<Pair<String, Boolean>>): String? {
    if (tools.size <= SHOWN_TOOLS + 1) return null
    val changing = tools.count { it.second }
    val some = tools.take(SHOWN_TOOLS).joinToString { it.first }
    return "$some and ${tools.size - SHOWN_TOOLS} more. " + when (changing) {
        0 -> "None of them changes what you saved."
        1 -> "One of the ${tools.size} changes what you saved."
        tools.size -> "All of them change what you saved."
        else -> "$changing of the ${tools.size} change what you saved."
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
private const val SHOWN_TOOLS = 3
