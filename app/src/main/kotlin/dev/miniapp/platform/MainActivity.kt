package dev.miniapp.platform

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.platform.ui.ActivityRoute
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.PlatformUi
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val requested = MutableStateFlow<Any?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) requested.value = requestedScreen(intent)
        setContent { PlatformUi(requested) }
    }

    /** The activity stays when dark mode is switched, so the system bar icons have to follow by hand. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestedScreen(intent)?.let { requested.value = it }
    }

    private fun requestedScreen(intent: Intent): Any? =
        if (Shortcuts.asksForActivity(intent)) ActivityRoute else Shortcuts.requestedAppId(intent)?.let(::AppRoute)
}
