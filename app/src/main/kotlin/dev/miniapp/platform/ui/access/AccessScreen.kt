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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import dev.miniapp.core.AccessState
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
