package dev.miniapp.companion

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import dev.miniapp.assistant.door.Door
import dev.miniapp.screens.Place
import dev.miniapp.studio.StudioApp
import dev.miniapp.studio.door.StudioDoor
import kotlinx.coroutines.launch

/** Where Studio lives, in the online process. No other app can start it. */
class StudioActivity : ComponentActivity(), StudioScreen {
    private val studio get() = OnlineParts.studio(this)
    private val platform get() = OnlineParts.platform(this)

    /** True once the first screen is there to be drawn. */
    private var shown = false

    /** Until when the window's picture may be held back, in milliseconds since the phone started. */
    private var holdUntil = 0L

    private val install = registerForActivityResult(StartActivityForResult()) {
        platform.answered(it.data?.getStringExtra(StudioDoor.EXTRA_ANSWER))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        platform.attach(this)
        enableEdgeToEdge()
        // Coming from the platform's screens and going back to them is no change of apps to watch.
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        // After Android made this screen again, the words have been handed over already.
        if (savedInstanceState == null && !change(intent)) suggest(intent)
        // The person comes from the platform's screen, which stays in view until this window has drawn. So the first
        // picture waits for the screen that answers, and is never an empty one. Not for long: a slow start still shows
        // the ground and the bar.
        hold()
        findViewById<View>(android.R.id.content).viewTreeObserver.addOnPreDrawListener {
            SystemClock.uptimeMillis() >= holdUntil || shown && !studio.isDeciding
        }
        setContent { StudioApp(studio, onPlace = ::go, onShown = { shown = true }) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The person chose Change for an app on Home, or tapped Make while a chat was still open here.
        if (!change(intent)) {
            studio.again()
            suggest(intent)
        }
        // Nothing is drawn until it is known which screen answers.
        hold()
    }

    private fun hold() {
        holdUntil = SystemClock.uptimeMillis() + HOLD_MILLIS
    }

    /** What the person typed or picked in the platform. It only fills the message field. */
    private fun suggest(intent: Intent) {
        // Android starts a screen that was closed with the intent it had, when it is opened from the list of recent
        // apps. Those words were handed over once already.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        intent.getStringExtra(EXTRA_WORDS)?.let(studio::suggest)
    }

    /** A draft on Home that the person goes on with, or an app there that they want to change. Its chat opens, and nothing is typed or sent for them. */
    private fun change(intent: Intent): Boolean {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        intent.getStringExtra(EXTRA_GO_ON)?.let {
            studio.goOn(it)
            return true
        }
        val id = intent.getStringExtra(EXTRA_CHANGE) ?: return false
        studio.change(id, intent.getStringExtra(EXTRA_CHANGE_NAME).orEmpty())
        return true
    }

    override fun onPause() {
        super.onPause()
        // Back on the start screen closes Studio. An idea that still waited there was not wanted.
        if (isFinishing) studio.forgetSuggestion()
        // Android keeps a picture of this screen and shows it when the person comes back, before anything here can
        // draw. A chat with nothing left to do gives way to the start then, so no picture of it is kept.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!studio.chatIsOver)
    }

    override fun onStop() {
        super.onStop()
        // Not when the phone is only turned, which makes this screen again as it was.
        if (!isChangingConfigurations) studio.left()
    }

    /** Opens one of the platform's places. The bar is the same there, so nothing moves. */
    private fun go(place: Place) {
        if (place == Place.MAKE) return
        val open = Intent(ACTION_PLACE).setClassName(Door.PACKAGE, Door.MAIN_CLASS)
            .putExtra(EXTRA_PLACE, place.name).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        startActivity(open, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())
        still()
    }

    private companion object {
        const val EXTRA_WORDS = "words"
        const val EXTRA_CHANGE = "change"
        const val EXTRA_GO_ON = "goOn"
        const val EXTRA_CHANGE_NAME = "changeName"
        const val ACTION_PLACE = "dev.miniapp.platform.PLACE"
        const val EXTRA_PLACE = "place"

        /** The longest that the first picture waits for its screen. */
        const val HOLD_MILLIS = 300L
    }

    override fun onDestroy() {
        super.onDestroy()
        platform.detach(this, forGood = isFinishing)
    }

    override fun startForAnswer(intent: Intent) = install.launch(intent)

    override fun start(intent: PendingIntent) {
        // From Android 14 on, the platform's screen opens only if this app, which is in front, says so.
        val options = ActivityOptions.makeCustomAnimation(this, 0, 0).apply {
            if (Build.VERSION.SDK_INT >= 34) setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        }.toBundle()
        // Nothing slides away.
        startIntentSender(
            intent.intentSender,
            null,
            Intent.FLAG_ACTIVITY_NO_ANIMATION,
            Intent.FLAG_ACTIVITY_NO_ANIMATION,
            0,
            options,
        )
        still()
    }

    /** Leaves for the platform without the movement of one app giving way to another. */
    private fun still() {
        if (Build.VERSION.SDK_INT < 34) @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}
