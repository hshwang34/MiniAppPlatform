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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.DataType
import dev.miniapp.core.Manifest
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.visibleText
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Radius
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.design.rememberHaptics
import dev.miniapp.platform.connections.addressAnswer
import dev.miniapp.platform.connections.named
import dev.miniapp.platform.connections.reachLines
import dev.miniapp.platform.connections.usesLines
import dev.miniapp.platform.ui.question.DropObscuredTouches
import dev.miniapp.platform.ui.question.SheetHandle
import dev.miniapp.screens.SmallButton
import dev.miniapp.screens.Tool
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
 * @param catalog the installer's, so that the question names exactly what the gateway will allow.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InstallSheet(
    plan: InstallPlan,
    from: String,
    catalog: Catalog,
    onInstall: () -> Unit,
    onClose: () -> Unit,
) {
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val haptics = rememberHaptics()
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
    val scope = rememberCoroutineScope()
    // "Not now" and the close button lower the sheet before they answer, as pulling it down does. Otherwise it would
    // be gone in one frame. Nothing can be installed on the way down.
    var leaving by remember(plan) { mutableStateOf(false) }
    val leave: () -> Unit = {
        if (!leaving) {
            leaving = true
            scope.launch { sheet.hide() }.invokeOnCompletion { onClose() }
        }
    }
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
        SheetHandle()
        // The sheet has a window of its own. A touch that came through another app's window installs nothing.
        DropObscuredTouches()
        Column(Modifier.padding(horizontal = Space.L.dp), Arrangement.spacedBy(Space.M.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll).testTag("package"),
                Arrangement.spacedBy(Space.L.dp),
            ) { Contents(plan, from, catalog, name, verb, leave) }
            if (settled && !seenAll) Support("Scroll to the end, then tap $verb.")
            val install = @Composable { modifier: Modifier ->
                // The title names the app. The choice is felt here, and the new tile is felt when it lands.
                MainButton(verb, onClick = {
                    haptics.tick()
                    onInstall()
                }, modifier, enabled = settled && seenAll && !leaving)
            }
            // On a phone on its side, the buttons beside each other leave more room for what there is to read.
            if (isShort()) Row(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                QuietButton("Not now", leave, Modifier.weight(1f))
                install(Modifier.weight(1f))
            } else Column(Modifier.padding(bottom = Space.L.dp), Arrangement.spacedBy(Space.S.dp)) {
                install(Modifier)
                QuietButton("Not now", leave)
            }
        }
    }
}

/** Everything the person agrees to. Only a long list of tools starts as a summary, with the whole list one tap away. */
@Composable
private fun Contents(
    plan: InstallPlan,
    from: String,
    catalog: Catalog,
    name: String,
    verb: String,
    onClose: () -> Unit,
) {
    val manifest = plan.pkg.manifest
    val version = visibleText(manifest.version)
    Column {
        // As every sheet that asks: the question, and a way out beside it. It does what "Not now" does.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading("$verb $name?", Modifier.weight(1f))
            Tool(dev.miniapp.screens.R.drawable.ic_close, "Close", onClose)
        }
        Support(
            when (val old = plan.replaces) {
                null -> "New app from $from. Version $version."
                else -> "From version ${visibleText(old.version)} to $version. What you saved stays."
            },
        )
        plan.replaces?.takeIf { it.name != manifest.name }?.let {
            Text("New name. It was called ${visibleText(it.name)}.")
        }
    }
    if (plan.turnsAccessOff) Part("The assistant's access will be turned off") {
        val changed = remember(plan, catalog) {
            plan.replaces?.let { old ->
                try {
                    changedInUpdate(Manifest.parse(old.manifestText, catalog), manifest, catalog)
                } catch (_: Exception) {
                    // The version on the phone can't be read any more, so nothing can be compared.
                    null
                }
            }
        }
        // The names are a help only: other details can differ too, and the full list follows.
        Text(
            "${changed?.let { "$it All it asks for is below." } ?: "This version asks for something different."} Turn access on again after the update.",
        )
    }
    Part("What $name can use") {
        // Written from the package, the catalog and the person's earlier answers, so that it is true for this app.
        // A new app has nothing on yet: it asks for each block and address when it first needs it. An update keeps
        // what was answered, and what it adds is named as new.
        val uses = remember(plan, catalog) { usesLines(manifest, catalog, plan.kept) }
        if (uses.isEmpty()) Text("Nothing on this phone.")
        for (line in uses) Text(line)
        for (line in remember(plan, catalog) { reachLines(manifest, catalog, addressAnswer(plan.kept)) }) Support(line)
    }
    if (manifest.dataTypes.isNotEmpty()) Part("What it saves on this phone") {
        for (type in manifest.dataTypes) {
            Text(visibleText("${type.title}: ${type.fieldTitles().joinToString()}"))
        }
    }
    val tools = shownTools(manifest)
    if (tools.isNotEmpty()) Part("What the assistant could do, if you allow it") {
        val short = remember(plan) { toolSummary(tools) }
        var all by rememberSaveable(plan.pkg.revision) { mutableStateOf(false) }
        if (short != null && !all) {
            Text(short.rights)
            short.names?.let { Support(it) }
            SmallButton("Show all ${tools.size}", { all = true })
        } else {
            for (tool in tools) Text(tool.line)
        }
        if (plan.replaces == null) Support("The assistant's access starts off.")
    }
}

/**
 * What an update saves, offers the assistant or asks to use that the version on the phone doesn't, and what it no
 * longer does, by name: "New: Note in Day. Gone: “Clear all”." Null when the difference has no name of its own, such as
 * a reworded reason. An app's own names are in quotes, as everywhere in the question.
 */
internal fun changedInUpdate(old: Manifest, new: Manifest, catalog: Catalog): String? {
    fun named(manifest: Manifest): Set<String> = buildSet {
        for (type in manifest.dataTypes) {
            // An app's own words stay in quotes, so they can't read as the platform's sentence.
            val title = "“${visibleText(type.title)}”"
            add(title)
            for (field in type.fieldTitles()) add("“${visibleText(field)}” in $title")
        }
        // With what it may do, so that an action that starts to change or delete counts as new.
        for (tool in shownTools(manifest)) if (tool.own) add(tool.line)
        for (request in manifest.access) when (request.capability) {
            Manifest.RECORDS -> add("its own saved data")
            Manifest.BLOCK -> catalog.block(request.name.orEmpty())?.let { add(it.named()) }
            Manifest.WEB -> if (catalog.ownAddresses) add("its own address")
        }
    }
    val before = named(old)
    val after = named(new)
    // A field of a new kind of item is named with it, and not once more.
    fun List<String>.withoutParts(whole: Set<String>) = filterNot { name -> whole.any { name.endsWith(" in $it") } }
    val added = (after - before).toList().let { it.withoutParts(it.toSet()) }
    val gone = (before - after).toList().let { it.withoutParts(it.toSet()) }
    return listOfNotNull(
        added.takeIf { it.isNotEmpty() }?.let { "New: ${it.joinToString()}." },
        gone.takeIf { it.isNotEmpty() }?.let { "Gone: ${it.joinToString()}." },
    ).joinToString(" ").ifEmpty { null }
}

/** One tool in the question. Everything about it comes from the platform, except its [name], which is always in quotes. */
internal data class ShownTool(val name: String, val own: Boolean, val changes: Boolean, val deletes: Boolean) {
    val line get() = "“$name”" + when {
        !changes -> ""
        !deletes -> " (changes what you saved)"
        own -> " (can change or delete what you saved)"
        else -> " (deletes what you saved)"
    }
}

/** The app's own tools first. The platform's basic ones are the same for every app. */
internal fun shownTools(manifest: Manifest): List<ShownTool> = manifest.offeredTools.map {
    // The format allows no quotes or brackets in a name, so an app can't end the quotes and go on in the platform's place.
    ShownTool(visibleText(toolWords(it.label)), it.provider == ToolProvider.APP, !it.readOnly, manifest.canDelete(it))
}.sortedBy { !it.own }

/** @property rights in the platform's words alone. [names] are a few of the app's own tools, if it has any. */
internal data class ToolSummary(val rights: String, val names: String?)

/** What all of many tools could do together. Null if there are so few that the list itself is short. */
internal fun toolSummary(tools: List<ShownTool>): ToolSummary? {
    if (tools.size <= SHOWN_TOOLS + 1) return null
    val all = tools.size
    val changing = tools.count { it.changes }
    val deleting = tools.count { it.deletes }
    val which = when (changing) {
        0 -> "None"
        1 -> "One"
        all -> "All"
        else -> "$changing"
    } + " of the $all"
    val rights = when {
        changing == 0 -> "$which changes what you saved."
        deleting == changing -> "$which can change or delete what you saved."
        else -> "$which ${if (changing == 1) "changes" else "change"} what you saved" + when (deleting) {
            0 -> "."
            1 -> ", and one of them can delete it."
            else -> ", and $deleting of them can delete it."
        }
    }
    val own = tools.filter { it.own }
    val more = own.size - SHOWN_TOOLS
    val names = own.take(SHOWN_TOOLS).joinToString { "“${it.name}”" } + if (more > 0) " and $more more" else ""
    return ToolSummary(rights, if (own.isEmpty()) null else "The app's own names: $names")
}

@Composable
private fun Part(title: String, content: @Composable () -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(Space.XS.dp)) {
        Heading(title, style = MaterialTheme.typography.titleSmall)
        content()
    }

private fun DataType.fieldTitles(): List<String> = (schema["properties"] as? JsonObject).orEmpty()
    .map { (key, field) -> ((field as? JsonObject)?.get("title") as? JsonPrimitive)?.content ?: key }

private const val SETTLE_MILLIS = 300L
private const val SHOWN_TOOLS = 3
