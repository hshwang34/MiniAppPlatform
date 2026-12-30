package dev.miniapp.assistant

import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.miniapp.design.Heading
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.QuietButton
import dev.miniapp.screens.Frame
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.Scrolling
import kotlinx.coroutines.launch

/** Set-up, once: be the phone's assistant. It also says whether the assistant can answer on this phone. */
class SetUpActivity : ComponentActivity() {
    /** Null while asking. */
    private var answers by mutableStateOf<PhoneAnswers?>(null)
    private var isAssistant by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PlatformTheme { MainLook { SetUp() } } }
    }

    override fun onResume() {
        super.onResume()
        isAssistant = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
        lifecycleScope.launch { answers = (application as HasPhoneDoor).phoneDoor.state() }
    }

    @Composable
    private fun SetUp() = Frame("Assistant", onBack = ::finish) {
        Scrolling {
            Column(verticalArrangement = Arrangement.spacedBy(32.dp)) {
                Step(
                    "Open it from any app",
                    if (isAssistant) "Swipe up from a bottom corner, or hold the power button if your phone uses that."
                    else "Choose MiniApps as the phone's digital assistant. It replaces the one you use now.",
                ) {
                    if (!isAssistant) QuietButton("Choose the assistant", {
                        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                    })
                }
                Step(
                    "It answers on this phone",
                    when (answers) {
                        PhoneAnswers.MISSING -> "Its model isn't on this phone yet."
                        PhoneAnswers.DAMAGED -> "Its model on this phone is damaged."
                        else -> "It works offline. Nothing you type leaves the phone."
                    },
                )
            }
        }
    }

    @Composable
    private fun Step(title: String, text: String, content: @Composable () -> Unit = {}) =
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(title)
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
}
