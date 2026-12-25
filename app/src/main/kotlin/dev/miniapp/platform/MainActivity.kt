package dev.miniapp.platform

import android.app.Notification
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.assistant.door.Door
import dev.miniapp.platform.notify.AppNotifier
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.platform.ui.ActivityRoute
import dev.miniapp.platform.ui.AppRoute
import dev.miniapp.platform.ui.PlatformUi
import dev.miniapp.platform.ui.YouRoute
import dev.miniapp.platform.ui.routeOf
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val requested = MutableStateFlow<Any?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) requested.value = requestedScreen(intent)
        // Android's opening screen stays until it is known which screen comes first, so no empty board shows between
        // the two. Never for long: whatever goes wrong, the app is shown.
        var ready = false
        val since = SystemClock.uptimeMillis()
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!ready && SystemClock.uptimeMillis() - since < MAX_WAIT_MILLIS) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
        setContent { PlatformUi(requested, onReady = { ready = true }) }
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
        // From Android's settings for a notification. Any app can send this too. It only opens the access screen.
        else if (intent.hasCategory(Notification.INTENT_CATEGORY_NOTIFICATION_PREFERENCES)) {
            AppNotifier.appOf(intent.getStringExtra(Notification.EXTRA_CHANNEL_ID))?.let(::AccessRoute) ?: YouRoute
        }
        // Any app can ask for this too. It only opens one of the platform's own places.
        else if (intent.action == ACTION_PLACE) routeOf(intent.getStringExtra(EXTRA_PLACE))
        else Shortcuts.requestedAppId(intent)?.let(::AppRoute)

    /** The making chat is in the companion, and the bar there leads back here. */
    companion object {
        const val ACTION_PLACE = Door.ACTION_PLACE
        const val EXTRA_PLACE = Door.EXTRA_PLACE
        private const val MAX_WAIT_MILLIS = 2000L
    }
}
