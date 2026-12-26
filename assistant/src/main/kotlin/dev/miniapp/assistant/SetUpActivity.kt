package dev.miniapp.assistant

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.miniapp.assistant.door.PhoneAnswers
import dev.miniapp.assistant.door.PhoneState
import dev.miniapp.design.Heading
import dev.miniapp.design.MainButton
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.Support
import dev.miniapp.screens.Frame
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.QuietButton
import dev.miniapp.screens.Scrolling
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Set-up, once: be the phone's assistant, and choose who answers. A computer has to be connected, and the microphone is
 * used if its agent can hear. This phone needs nothing more.
 */
class SetUpActivity : ComponentActivity() {
    private val computer by lazy { Computer(this) }
    private val chosen by lazy { Chosen(this) }
    private var who by mutableStateOf<WhoAnswers?>(null)
    /** Null while asking, and if MiniApps doesn't answer. */
    private var phone by mutableStateOf<PhoneState?>(null)
    private var isAssistant by mutableStateOf(false)
    private var canListen by mutableStateOf(false)
    private var hears by mutableStateOf(false)
    private var message by mutableStateOf<String?>(null)
    private var connecting by mutableStateOf(false)

    private val askMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { given ->
        refresh()
        // Android does not ask again after two refusals.
        if (!given && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) openAppSettings()
    }
    private val askNetwork = registerForActivityResult(ActivityResultContracts.RequestPermission()) { tryComputer() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PlatformTheme { MainLook { SetUp() } } }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        isAssistant = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
        hears = computer.hears
        canListen = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        who = chosen.who
        lifecycleScope.launch {
            val door = DoorClient(applicationContext)
            try {
                phone = door.phoneState()
                who = WhoAnswers.of(chosen.who, phone!!)
            } catch (_: DoorClosed) {
                phone = null
                who = chosen.who ?: WhoAnswers.COMPUTER
            } finally {
                door.close()
            }
        }
    }

    private fun choose(one: WhoAnswers) {
        chosen.who = one
        who = one
    }

    @Composable
    private fun SetUp() = Frame("MiniApps Assistant", onBack = ::finish) { Scrolling { Column(verticalArrangement = Arrangement.spacedBy(32.dp)) {
        Step(
            "Open it from any app",
            if (isAssistant) "Swipe up from a bottom corner, or hold the power button if your phone uses that."
            else "Choose MiniApps Assistant as the phone's digital assistant. It replaces the one you use now.",
        ) {
            if (!isAssistant) QuietButton("Choose the assistant", {
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            })
        }
        WhoAnswersStep()
        if (who == WhoAnswers.COMPUTER) ComputerSteps()
        Step("About this app", "It is built with work that other people share.") {
            QuietButton("Licenses", { startActivity(Intent(this@SetUpActivity, LicensesActivity::class.java)) })
        }
    } } }

    @Composable
    private fun WhoAnswersStep() = Step("Who answers", "You can change this at any time.") {
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val canAnswer = phone?.canAnswer == true
            Choice(
                WhoAnswers.PHONE,
                // One sentence each. While it can't be chosen, the reason is what matters.
                when (phone?.answers) {
                    PhoneAnswers.MISSING -> "It isn't set up on this phone yet."
                    PhoneAnswers.DAMAGED -> "Its files on this phone are damaged."
                    else -> "Nothing leaves the phone, but it is slower and makes more mistakes."
                },
                enabled = canAnswer,
            )
            Choice(WhoAnswers.COMPUTER, "It can use a cloud service.")
        }
    }

    @Composable
    private fun Choice(one: WhoAnswers, text: String, enabled: Boolean = true) = Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(who == one, enabled, Role.RadioButton) { choose(one) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(who == one, onClick = null, enabled = enabled)
        Column {
            Text(whoAnswers(one).orEmpty(), style = MaterialTheme.typography.bodyLarge)
            Support(text)
        }
    }

    @Composable
    private fun ComputerSteps() {
        // Only an agent that can hear has a use for the microphone.
        if (hears) Step(
            "Talk to it",
            if (canListen) "It listens only while its panel is open."
            else "It listens only while its panel is open. Without the microphone you can still type.",
        ) {
            if (!canListen) QuietButton("Allow the microphone", { askMicrophone.launch(Manifest.permission.RECORD_AUDIO) })
        }
        Step(
            "Connect to your computer",
            "The assistant runs there and shows an address and a pairing code. What you type or say, and what it reads " +
                "from apps you allowed, goes to that computer." +
                if (Build.VERSION.SDK_INT >= 37) " Android will ask about nearby devices: that is this computer." else "",
        ) {
            var address by rememberSaveable { mutableStateOf(computer.address) }
            var code by rememberSaveable { mutableStateOf("") }
            Field("Address", address, KeyboardType.Uri) { address = it }
            Field("Pairing code", code, KeyboardType.Password) { code = it }
            MainButton(if (connecting) "Connecting" else "Connect", {
                computer.save(address, code)
                if (Build.VERSION.SDK_INT >= 37) askNetwork.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) else tryComputer()
            }, enabled = !connecting && address.isNotBlank() && code.isNotBlank())
            message?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }

    @Composable
    private fun Step(title: String, text: String, content: @Composable () -> Unit) =
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(title)
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }

    /** The label stays above what is typed. The keyboard is told not to learn or to correct either of them. */
    @Composable
    private fun Field(label: String, text: String, keyboard: KeyboardType, onText: (String) -> Unit) = BasicTextField(
        text, onText, Modifier.fillMaxWidth().semantics { contentDescription = label },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = keyboard),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
        decorationBox = { field ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = 64.dp).background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.medium)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                Arrangement.Center,
            ) {
                Support(label)
                field()
            }
        },
    )

    private fun tryComputer() {
        connecting = true
        message = null
        lifecycleScope.launch {
            message = try {
                hears = computer.pass().hears
                "Connected. Open the assistant from any app."
            } catch (e: CancellationException) {
                throw e
            } catch (_: Computer.WrongCode) {
                "The computer answered, but the pairing code is not right."
            } catch (_: Exception) {
                "No answer from that address. Check that the assistant is running there."
            } finally {
                connecting = false
            }
        }
    }

    private fun openAppSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
