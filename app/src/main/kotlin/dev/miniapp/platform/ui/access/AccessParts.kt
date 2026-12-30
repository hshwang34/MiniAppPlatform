package dev.miniapp.platform.ui.access

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.AccessState
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.BlockAccess
import dev.miniapp.core.Grant
import dev.miniapp.core.LoggedRequest
import dev.miniapp.core.Manifest
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.visibleText
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.connections.named
import dev.miniapp.platform.connections.result
import dev.miniapp.platform.connections.says
import dev.miniapp.platform.connections.what
import dev.miniapp.screens.SmallButton

/**
 * One block of the catalog, or the app's own addresses. A block with several types, such as health, has a switch for
 * each. The words under a switch only say what it is. Turning one on shows the platform's question itself, the same
 * one the app would bring up, and only a yes there turns it on. Turning one off needs no question.
 */
@Composable
internal fun BlockChoices(
    manifest: Manifest,
    access: BlockAccess,
    catalog: Catalog,
    onChange: (Boolean, Set<String>?) -> Unit,
) {
    val on = access.state == AccessState.ALLOWED
    if (access.name == Grant.WEB) {
        val asked = manifest.access.firstOrNull { it.capability == Manifest.WEB }
        Choice(
            if (manifest.webAddresses.size == 1) "Its own address" else "Its own addresses",
            "Anything you save in this app can be sent there. We don't know who runs it or what they do with it." +
                asked?.let { " The app says: ${visibleText(it.reason)}" }.orEmpty(),
            on,
        ) { onChange(it, null) }
        // In full, and in letters that can't be mistaken for one another.
        for (address in manifest.webAddresses) Text(visibleText(address), fontFamily = FontFamily.Monospace)
        return
    }
    val block = catalog.block(access.name) ?: return
    val reason = manifest.block(access.name)?.let { " The app says: ${visibleText(it.reason)}" }.orEmpty()
    val types = block.operations.filter { it.name in access.declared }
    if (block.kind == BlockKind.PHONE && types.size > 1) {
        Text(block.title)
        if (reason.isNotEmpty()) Support(reason.trim())
        val allowed = if (on) access.operations.toSet() else emptySet()
        for (type in types) {
            Choice(type.title, type.says, type.name in allowed) { now ->
                val next = if (now) allowed + type.name else allowed - type.name
                onChange(next.isNotEmpty(), next.takeIf { it.isNotEmpty() })
            }
        }
    } else {
        Choice(block.named(), block.says(access.declared).joinToString(" ") + reason, on) { onChange(it, null) }
    }
    block.credit?.let { credit ->
        Support(visibleText(credit))
        val context = LocalContext.current
        // A page can't open a link, so the platform shows where the data comes from.
        // The catalog names the site, and it was checked when the catalog was read: https, a plain name, no query.
        block.creditUrl?.let { link ->
            SmallButton("Open ${link.removePrefix("https://").trimEnd('/')}", { openLink(context, link) })
        }
    }
}

/** The newest first. It says what was asked and where, and for the phone's own data only that it was read. */
@Composable
internal fun RequestLog(log: List<LoggedRequest>, catalog: Catalog) {
    if (log.isEmpty()) {
        Text("Nothing yet.")
        return
    }
    val context = LocalContext.current
    for (line in log) Column(Modifier.padding(vertical = Space.XS.dp)) {
        Text(line.what(catalog))
        line.sent?.let { Support(visibleText(it)) }
        val time = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL
        val first = DateUtils.formatDateTime(context, line.at, time)
        Support(
            listOfNotNull(
                if (line.times > 1) "${line.times} times, from $first to ${DateUtils.formatDateTime(
                    context,
                    line.lastAt,
                    time,
                )}" else first,
                line.result(),
            ).joinToString(". "),
        )
    }
}

private fun openLink(context: Context, link: String) = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
} catch (_: ActivityNotFoundException) {
    // No browser on this phone. The words above still say where the data comes from.
}

/**
 * What "Can make changes" means as the reading switch stands, in the gateway's own terms: adding an item needs no
 * reading, the platform's change and delete do, and an action of the app's own runs either way. The words are the
 * same whether the switch is on or off: the switch itself shows that.
 *
 * @param manifest null when the app's description can't be read. Then the assistant has no tools for it at all.
 */
internal fun changesLine(access: AssistantAccess, manifest: Manifest?, name: String): String {
    val usable = manifest?.offeredTools.orEmpty().filter { !it.readOnly }
    if (usable.isEmpty()) return "$name has nothing the assistant can change."
    if (access.read) return "It saves at once, deletions too. Undo in Activity."
    val adds = usable.any { it.provider == ToolProvider.PLATFORM && it.annotations.destructive != true }
    val own = usable.any { it.provider == ToolProvider.APP }
    val only = when {
        adds && own -> "adds and $name's own actions only"
        adds -> "adds only"
        own -> "$name's own actions only"
        else -> return "Without reading: no changes."
    }
    return "Without reading: $only. Undo in Activity."
}

/** The one notice about Android's own setting. It names what is lost by it. */
@Composable
internal fun NoticesOff(changes: Boolean, onTurnOn: () -> Unit) {
    Support(
        if (changes) "Notifications are off for MiniApps, so no notification with Undo follows a change."
        else "Notifications are off for MiniApps in the phone's settings.",
    )
    SmallButton("Turn on notifications", onTurnOn)
}

/**
 * @param state what a screen reader says in place of "on" or "off", where that alone would mislead.
 */
@Composable
internal fun Choice(
    title: String,
    detail: String,
    on: Boolean,
    enabled: Boolean = true,
    state: String? = null,
    onChange: (Boolean) -> Unit,
) {
    // One that can't be used never looks on, and a screen reader is told what is shown. [state] says why.
    val shown = on && enabled
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(
            shown,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onChange,
        )
            .semantics { state?.let { stateDescription = it } }
            .padding(vertical = Space.S.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.M.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Support(detail)
        }
        // Its outline stays, in dark too, so the row still reads as a switch.
        val quiet = MaterialTheme.colorScheme.outlineVariant
        Switch(
            checked = shown,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                disabledUncheckedTrackColor = Color.Transparent,
                disabledUncheckedBorderColor = quiet,
                disabledUncheckedThumbColor = quiet,
            ),
        )
    }
}
