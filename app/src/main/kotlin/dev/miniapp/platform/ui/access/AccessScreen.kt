package dev.miniapp.platform.ui.access

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.AccessState
import dev.miniapp.core.AppAccess
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Grant
import dev.miniapp.core.Manifest
import dev.miniapp.core.visibleText
import dev.miniapp.design.Heading
import dev.miniapp.design.Panel
import dev.miniapp.design.ProblemCard
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.connections.AddressAnswer
import dev.miniapp.platform.connections.LocationPermission
import dev.miniapp.platform.connections.locationSettingLine
import dev.miniapp.platform.connections.reachLines
import dev.miniapp.platform.connections.says
import dev.miniapp.platform.connections.what
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.PlatformScaffold
import dev.miniapp.platform.ui.back
import dev.miniapp.platform.ui.question.GuardedFromOverlays
import dev.miniapp.platform.ui.question.RemoveViewModel
import dev.miniapp.platform.ui.question.Removing
import dev.miniapp.screens.SmallButton
import kotlinx.coroutines.flow.update

/** What an app and the assistant may do, and every switch for it. */
@Composable
fun AccessScreen(
    appId: String,
    navigation: NavController,
    model: AccessViewModel = hiltViewModel(),
    removal: RemoveViewModel = hiltViewModel(),
) {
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
            val phone = rememberPhonePermissions(model.location)
            AssistantPanel(current, phone) { model.set(appId, it) }
            AppPanel(current, model.catalog, phone) { block, on, operations ->
                model.setBlock(appId, block, on, operations)
            }
            current.outside?.let { outside ->
                NotificationsPanel(current, outside, phone) { model.setNotifications(appId, it) }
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

/** What Android itself allows MiniApps now, which comes before every switch on this screen. */
@Stable
private class PhonePermissions(private val context: Context, private val location: LocationPermission) {
    /** The permission for notifications, if it is missing. */
    var noNotices by mutableStateOf(ChangeNotices.missingPermission(context))
        private set
    var whereGranted by mutableStateOf(location.granted)
        private set
    private var askedAt = 0L

    fun readAgain() {
        noNotices = ChangeNotices.missingPermission(context)
        whereGranted = location.granted
    }

    /** Asks for notifications, or opens the settings where nobody would be asked. */
    fun turnOnNotices(ask: (permission: String) -> Unit) {
        val permission = noNotices ?: return notificationSettings(context)
        askedAt = SystemClock.elapsedRealtime()
        ask(permission)
    }

    fun answered(granted: Boolean) {
        noNotices = ChangeNotices.missingPermission(context)
        // After two refusals Android answers at once and asks nobody. Then only the settings are left.
        if (!granted && SystemClock.elapsedRealtime() - askedAt < ASKED_NOBODY_MILLIS) notificationSettings(context)
    }
}

@Composable
private fun rememberPhonePermissions(location: LocationPermission): PhonePermissions {
    val context = LocalContext.current
    val phone = remember { PhonePermissions(context, location) }
    // The person may come back from the settings.
    LifecycleResumeEffect(Unit) {
        phone.readAgain()
        onPauseOrDispose {}
    }
    return phone
}

/** Android's own question comes only from this button, whose words say what it is about. */
@Composable
private fun NoticesOff(changes: Boolean, phone: PhonePermissions) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), phone::answered)
    NoticesOff(changes) { phone.turnOnNotices(ask::launch) }
}

@Composable
private fun AssistantPanel(
    access: ShownAccess,
    phone: PhonePermissions,
    onChange: ((AssistantAccess) -> AssistantAccess) -> Unit,
) = Panel {
    val name = access.app.name
    val assistant = access.assistant
    Heading("What the assistant can do")
    Choice("Can read $name", "It sees what is saved in it.", assistant.read) { on -> onChange { it.copy(read = on) } }
    HorizontalDivider()
    // One sentence, and a true one for each way the two switches can stand.
    Choice("Can make changes", changesLine(assistant, access.manifest, name), assistant.change) { on ->
        onChange { it.copy(change = on) }
    }
    // Said once on this screen: under Notifications, where there is such a card.
    if (access.outside == null && assistant.change && phone.noNotices != null) NoticesOff(true, phone)
}

/** @param onBlock turns a block on or off, with the operations that are allowed, or null for all of them. */
@Composable
private fun AppPanel(
    access: ShownAccess,
    catalog: Catalog,
    phone: PhonePermissions,
    onBlock: (block: String, on: Boolean, operations: Set<String>?) -> Unit,
) = Panel {
    Heading("What ${access.app.name} can use")
    val manifest = access.manifest
    val outside = access.outside
    if (manifest == null) Text("Its description can't be read, so it can't be used. An update may fix that.")
    else if (manifest.access.isEmpty()) Text("Nothing on this phone.")
    for (request in manifest?.access.orEmpty().filter { it.capability == Manifest.RECORDS }) {
        Text("Its own saved data. The app says: ${visibleText(request.reason)}")
    }
    if (manifest == null || outside == null) return@Panel
    for (block in outside.blocks) {
        HorizontalDivider()
        BlockChoices(manifest, block, catalog) { on, operations -> onBlock(block.name, on, operations) }
    }
    // Android's own permission is for all of MiniApps. After a real no it asks nobody again, so this is the way back.
    locationSettingLine(manifest, catalog, phone.whereGranted)?.let { line ->
        val context = LocalContext.current
        Support(line)
        SmallButton("Open settings", { appSettings(context) })
    }
    // Written from the app's description, so that it is true for this app.
    val address = when (outside.blocks.find { it.name == Grant.WEB }?.state) {
        AccessState.ALLOWED -> AddressAnswer.ALLOWED
        AccessState.OFF -> AddressAnswer.OFF
        else -> AddressAnswer.NOT_ASKED
    }
    for (line in reachLines(manifest, catalog, address)) Support(line)
}

@Composable
private fun NotificationsPanel(
    access: ShownAccess,
    outside: AppAccess,
    phone: PhonePermissions,
    onChange: (Boolean) -> Unit,
) = Panel {
    Heading("Notifications")
    // The phone's own setting decides first. While it is off, the switch below changes nothing, so it can't be used and
    // doesn't look on. What was chosen holds again once the setting is on.
    val off = phone.noNotices != null
    if (off) NoticesOff(access.assistant.change, phone)
    Choice(
        "Can notify you",
        // The channel is silent by decision. Said plainly, so nobody waits for a sound.
        "Without sound. ${access.app.name} writes them and sets the time. Up to 6 a day.",
        outside.facts.notificationsOn,
        enabled = !off,
        state = if (off) "Off, because notifications are off for MiniApps in the phone's settings" else null,
        onChange = onChange,
    )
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
