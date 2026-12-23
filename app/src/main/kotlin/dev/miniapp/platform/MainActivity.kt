package dev.miniapp.platform

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.platform.ui.PlatformUi
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val requestedApp = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) requestedApp.value = Shortcuts.requestedAppId(intent)
        setContent { PlatformUi(requestedApp) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Shortcuts.requestedAppId(intent)?.let { requestedApp.value = it }
    }
}
