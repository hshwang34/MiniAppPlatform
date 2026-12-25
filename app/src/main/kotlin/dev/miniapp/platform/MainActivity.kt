package dev.miniapp.platform

import android.app.Notification
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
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
        if (requested.value != null) arriveAtOnce()
        // Android's opening screen stays until it is known which screen comes first, so no empty board shows between
        // the two. Never for long: whatever goes wrong, the app is shown.
        holdPicture(MAX_WAIT_MILLIS)
        setContent { PlatformUi(requested, onReady = { ready = true }, onRequestShown = { ready = true }) }
    }

    private var ready = false

    /**
     * Draws nothing until [ready] is true again. What was on the screen before, here or in the app the person comes
     * from, stays in sight for that long, so nothing shows in between that nobody asked for.
     */
    private fun holdPicture(longest: Long) {
        ready = false
        val since = SystemClock.uptimeMillis()
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!ready && SystemClock.uptimeMillis() - since < longest) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
    }

    /** A screen that was asked for from another app takes that app's place without Android's own slide between them. */
    private fun arriveAtOnce() {
        if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    /** Only for that one arrival. Opened from the phone's home screen, it comes as every app does. */
    override fun onStop() {
        super.onStop()
        if (Build.VERSION.SDK_INT >= 34) clearOverrideActivityTransition(OVERRIDE_TRANSITION_OPEN)
    }

    /** The activity stays when dark mode is switched, so the system bar icons have to follow by hand. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val screen = requestedScreen(intent) ?: return
        // Set here and now, before this window is shown again. The screen that was left is never drawn on the way:
        // the picture waits for the one that was asked for.
        requested.value = screen
        arriveAtOnce()
        holdPicture(MAX_SWITCH_MILLIS)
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
        private const val MAX_SWITCH_MILLIS = 500L
    }
}
