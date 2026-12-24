package dev.miniapp.platform

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.assistant.door.Door
import dev.miniapp.platform.ui.ActivityRoute
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.PlatformUi
import dev.miniapp.platform.ui.routeOf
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
        if (Shortcuts.asksForActivity(intent)) ActivityRoute
        // Any app can ask for this too. It only opens one of the platform's own places.
        else if (intent.action == ACTION_PLACE) routeOf(intent.getStringExtra(EXTRA_PLACE))
        else Shortcuts.requestedAppId(intent)?.let(::AppRoute)

    /** The making chat is in the companion, and the bar there leads back here. */
    companion object {
        const val ACTION_PLACE = Door.ACTION_PLACE
        const val EXTRA_PLACE = Door.EXTRA_PLACE
    }
}
