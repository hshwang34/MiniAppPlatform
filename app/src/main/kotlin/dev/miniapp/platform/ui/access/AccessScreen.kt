package dev.miniapp.platform.ui.access

import dev.miniapp.platform.connections.locationSettingLine
import dev.miniapp.platform.connections.LocationPermission
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.catalog.BlockKind
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.AccessState
import dev.miniapp.core.AppAccess as OutsideAccess
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.BlockAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.Grant
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.LoggedRequest
import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.ToolProvider
import dev.miniapp.core.visibleText
import dev.miniapp.design.Heading
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.QuietButton
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.PlatformScaffold
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.back
import dev.miniapp.platform.ui.question.GuardedFromOverlays
import dev.miniapp.platform.ui.question.RemoveViewModel
import dev.miniapp.platform.ui.question.Removing
import dev.miniapp.screens.SmallButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.connections.AccessSwitches
import dev.miniapp.platform.connections.CompanionBroker
import dev.miniapp.platform.connections.PlatformAsker
import dev.miniapp.platform.connections.AddressAnswer
import dev.miniapp.platform.connections.named
import dev.miniapp.platform.connections.reachLines
import dev.miniapp.platform.connections.result
import dev.miniapp.platform.connections.says
import dev.miniapp.platform.connections.services
import dev.miniapp.platform.connections.what
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * @property manifest null when it can't be read, for example since an update of the platform with stricter rules.
 * @property outside the blocks and addresses the app asks for, its notifications and its request log. Null when the
 * description can't be read.
 */
data class AppAccess(
    val app: InstalledApp,
    val manifest: Manifest?,
    val assistant: AssistantAccess,
    val outside: OutsideAccess? = null,
)

@HiltViewModel
class AccessViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    asker: PlatformAsker,
    val location: LocationPermission,
) : PlatformViewModel() {
    /** The gateway's own, so that the screen names exactly what the gateway allows. */
    val catalog get() = gateway.catalog
    private val _access = MutableStateFlow<AppAccess?>(null)
    val access: StateFlow<AppAccess?> = _access.asStateFlow()
    private val switches = AccessSwitches(gateway, asker)

    /** Fair, so taps are saved in the order they were made. */
    private val saving = Mutex()

    fun load(appId: String) = attempt { saving.withLock { refresh(appId) } }

    fun set(appId: String, change: (AssistantAccess) -> AssistantAccess) {
        // Shown at once, so a second quick tap starts from what the first one chose.
        _access.update { it?.copy(assistant = change(it.assistant)) }
        attempt {
            saving.withLock {
                try {
                    gateway.updateAssistantAccess(appId, change)
                } catch (e: Exception) {
                    refresh(appId)
                    throw e
                }
            }
        }
    }

    /** A block, or the app's own addresses as the block `web`. The screen shows what was saved, whatever was tapped. */
    fun setBlock(appId: String, block: String, on: Boolean, operations: Set<String>? = null) = attempt {
        saving.withLock {
            try {
                switches.set(appId, block, on, operations)
            } finally {
                refresh(appId)
            }
        }
    }

    fun setNotifications(appId: String, on: Boolean) = attempt {
        saving.withLock {
            try {
                gateway.setNotifications(appId, on)
            } finally {
                refresh(appId)
            }
        }
    }

    fun addShortcut(app: InstalledApp) = attempt {
        if (!Shortcuts.requestPin(context, app)) throw Refusal(
            RefusalCode.PHONE_UNSUPPORTED,
            "Your home screen app doesn't support shortcuts.",
        )
    }

    private suspend fun refresh(appId: String) {
        _access.value = gateway.accessOf(appId)
    }
}

internal suspend fun Gateway.accessOf(appId: String): AppAccess {
    val app = app(appId)
    val manifest = try {
        Manifest.parse(app.manifestText, catalog)
    } catch (_: Exception) {
        null
    }
    val outside = manifest?.let {
        try {
            appAccess(appId)
        } catch (_: Refusal) {
            null
        }
    }
    return AppAccess(app, manifest, assistantAccess(appId), outside)
}

@Composable
fun AccessScreen(appId: String, navigation: NavController, model: AccessViewModel = hiltViewModel(), removal: RemoveViewModel = hiltViewModel()) {
    val access by model.access.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val notRemoved by removal.problem.collectAsStateWithLifecycle()
    LaunchedEffect(appId) { model.load(appId) }
    // Every switch here agrees to something, as a question does. So this screen has a question's protection.
    GuardedFromOverlays()
    Removing(removal) {
        navigation.back()
        // The app's own screen has nothing to show any more.
        if (navigation.currentDestination?.hasRoute<AppRoute>() == true) navigation.back()
    }

    PlatformScaffold("Access", navigation) { padding ->
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(padding),
            verticalArrangement = Arrangement.spacedBy(Space.L.dp),
        ) {
            ProblemCard(problem, model::dismissProblem)
            ProblemCard(notRemoved, removal::dismissProblem)
            val current = access ?: return@Column
            val name = current.app.name
            val context = LocalContext.current
            var missing by remember { mutableStateOf(ChangeNotices.missingPermission(context)) }
            var askedAt by remember { mutableLongStateOf(0L) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                missing = ChangeNotices.missingPermission(context)
                // After two refusals Android answers at once and asks nobody. Then only the settings are left.
                if (!granted && SystemClock.elapsedRealtime() - askedAt < ASKED_NOBODY_MILLIS) notificationSettings(context)
            }
            // Android's own question comes only from this button, whose words say what it is about.
            val turnOn = {
                val permission = missing
                if (permission == null) notificationSettings(context) else {
                    askedAt = SystemClock.elapsedRealtime()
                    ask.launch(permission)
                }
            }
            var whereGranted by remember { mutableStateOf(model.location.granted) }
            // The person may come back from the settings.
            LifecycleResumeEffect(Unit) {
                missing = ChangeNotices.missingPermission(context)
                whereGranted = model.location.granted
                onPauseOrDispose {}
            }
            Panel {
                Heading("What the assistant can do")
                Choice("Can read $name", "It sees what is saved in it.", current.assistant.read) { on ->
                    model.set(appId) { it.copy(read = on) }
                }
                HorizontalDivider()
                // One sentence, and a true one for each way the two switches can stand.
                Choice("Can make changes", changesLine(current.assistant, current.manifest, name), current.assistant.change) { on ->
                    model.set(appId) { it.copy(change = on) }
                }
                // Said once on this screen: under Notifications, where there is such a card.
                if (current.outside == null && current.assistant.change && missing != null) NoticesOff(true, turnOn)
            }
            Panel {
                Heading("What $name can use")
                val manifest = current.manifest
                val outside = current.outside
                if (manifest == null) Text("Its description can't be read, so it can't be used. An update may fix that.")
                else if (manifest.access.isEmpty()) Text("Nothing on this phone.")
                for (request in manifest?.access.orEmpty().filter { it.capability == Manifest.RECORDS }) {
                    Text("Its own saved data. The app says: ${visibleText(request.reason)}")
                }
                if (manifest != null && outside != null) {
                    for (block in outside.blocks) {
                        HorizontalDivider()
                        BlockChoices(manifest, block, model.catalog) { on, operations -> model.setBlock(appId, block.name, on, operations) }
                    }
                    // Android's own permission is for all of MiniApps. After a real no it asks nobody again, so this
                    // is the way back.
                    locationSettingLine(manifest, model.catalog, whereGranted)?.let { line ->
                        Support(line)
                        SmallButton("Open settings", { appSettings(context) })
                    }
                    // Written from the app's description, so that it is true for this app.
                    val address = when (outside.blocks.find { it.name == Grant.WEB }?.state) {
                        AccessState.ALLOWED -> AddressAnswer.ALLOWED
                        AccessState.OFF -> AddressAnswer.OFF
                        else -> AddressAnswer.NOT_ASKED
                    }
                    for (line in reachLines(manifest, model.catalog, address)) Support(line)
                }
            }
            current.outside?.let { outside ->
                Panel {
                    Heading("Notifications")
                    // The phone's own setting decides first. While it is off, the switch below changes nothing, so it
                    // can't be used and doesn't look on. What was chosen holds again once the setting is on.
                    val off = missing != null
                    if (off) NoticesOff(current.assistant.change, turnOn)
                    Choice(
                        "Can notify you",
                        // The channel is silent by decision. Said plainly, so nobody waits for a sound.
                        "Without sound. $name writes them and sets the time. Up to 6 a day.",
                        outside.facts.notificationsOn,
                        enabled = !off,
                        state = if (off) "Off, because notifications are off for MiniApps in the phone's settings" else null,
                    ) { on -> model.setNotifications(appId, on) }
                }
                Panel {
                    Heading("What it asked for")
                    RequestLog(outside.log, model.catalog)
                }
            }
            QuietButton("Add to phone's home screen", onClick = { model.addShortcut(current.app) })
            QuietButton("Remove app", onClick = { removal.ask(appId) })
            Support("Version ${current.app.version}")
        }
    }
}

/**
 * One block of the catalog, or the app's own addresses. A block with several types, such as health, has a switch for
 * each. The words under a switch only say what it is. Turning one on shows the platform's question itself, the same
 * one the app would bring up, and only a yes there turns it on. Turning one off needs no question.
 */
@Composable
private fun BlockChoices(manifest: Manifest, access: BlockAccess, catalog: Catalog, onChange: (Boolean, Set<String>?) -> Unit) {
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
        block.creditUrl?.let { link -> SmallButton("Open ${link.removePrefix("https://").trimEnd('/')}", { openLink(context, link) }) }
    }
}

/** The newest first. It says what was asked and where, and for the phone's own data only that it was read. */
@Composable
private fun RequestLog(log: List<LoggedRequest>, catalog: Catalog) {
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
                if (line.times > 1) "${line.times} times, from $first to ${DateUtils.formatDateTime(context, line.lastAt, time)}" else first,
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
private fun NoticesOff(changes: Boolean, onTurnOn: () -> Unit) {
    Support(
        if (changes) "Notifications are off for MiniApps, so no notification with Undo follows a change."
        else "Notifications are off for MiniApps in the phone's settings.",
    )
    SmallButton("Turn on notifications", onTurnOn)
}

/** An answer that comes sooner than this was given by Android itself, without a question. */
private const val ASKED_NOBODY_MILLIS = 400L

/** Where Android's permissions for MiniApps are, location among them. */
private fun appSettings(context: Context) = context.startActivity(
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
)

/** Android stops showing its question after two refusals. This always works. */
private fun notificationSettings(context: Context) = context.startActivity(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
)

/**
 * @param state what a screen reader says in place of "on" or "off", where that alone would mislead.
 */
@Composable
private fun Choice(
    title: String, detail: String, on: Boolean, enabled: Boolean = true, state: String? = null, onChange: (Boolean) -> Unit,
) {
    // One that can't be used never looks on, and a screen reader is told what is shown. [state] says why.
    val shown = on && enabled
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(shown, enabled = enabled, role = Role.Switch, onValueChange = onChange)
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
            checked = shown, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(disabledUncheckedTrackColor = Color.Transparent, disabledUncheckedBorderColor = quiet, disabledUncheckedThumbColor = quiet),
        )
    }
}
