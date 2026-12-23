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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.miniapp.design.MainButton
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.QuietButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Set-up, once: be the phone's assistant, connect to the computer with the agent, and use the microphone if it can hear. */
class SetUpActivity : ComponentActivity() {
    private val computer by lazy { Computer(this) }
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
        setContent { PlatformTheme { Surface(Modifier.fillMaxSize()) { SetUp() } } }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        isAssistant = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
        hears = computer.hears
        canListen = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    @Composable
    private fun SetUp() = Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text("MiniApps Assistant", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
        Step(
            "Open it from any app",
            if (isAssistant) "Swipe up from a bottom corner, or hold the power button if your phone uses that."
            else "Choose MiniApps Assistant as the phone's digital assistant. It replaces the one you use now.",
        ) {
            if (!isAssistant) QuietButton("Choose the assistant", {
                startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            })
        }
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
            "The agent runs there. It shows an address and a pairing code when it starts. What you type or say, and what " +
                "it reads from mini-apps you allowed, goes to that computer." +
                if (Build.VERSION.SDK_INT >= 37) " Android will ask about nearby devices. That means this computer." else "",
        ) {
            var address by rememberSaveable { mutableStateOf(computer.address) }
            var code by rememberSaveable { mutableStateOf("") }
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Address") }, singleLine = true)
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text("Pairing code") }, singleLine = true)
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
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }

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
                "No answer from that address. Check that the agent is running."
            } finally {
                connecting = false
            }
        }
    }

    private fun openAppSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
}
