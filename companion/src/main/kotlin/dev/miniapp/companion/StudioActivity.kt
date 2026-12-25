package dev.miniapp.companion

import android.content.ActivityNotFoundException
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.screens.Place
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.miniapp.design.Heading
import dev.miniapp.design.PlatformTheme
import dev.miniapp.design.QuietButton
import dev.miniapp.design.Space
import dev.miniapp.studio.StudioApp
import dev.miniapp.studio.door.StudioDoor
import kotlinx.coroutines.launch

/** Where Studio lives. Only the platform can start it, and nothing in its intent is looked at. */
class StudioActivity : ComponentActivity(), StudioScreen {
    private val app get() = application as CompanionApp
    private val platform get() = app.platform
    /** True once it is known that the real platform is on this phone, which only it can open this screen from. */
    private var checked by mutableStateOf(false)
    private var problem by mutableStateOf<PlatformProblem?>(null)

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
        // Android can tell at once whether the platform is the real one, so Studio is there in the first picture. The
        // slower question below, whether both apps are of one version, takes Studio away again if the answer is no.
        checked = OtherApp.find(this, Door.PLATFORM_PACKAGE) == OtherApp.TRUSTED
        // Both apps look like one, so coming from the platform and going back to it is no change of apps to watch.
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        // After Android made this screen again, the words have been handed over already.
        if (savedInstanceState == null) suggest(intent)
        // The person comes from the platform's screen, which stays in view until this window has drawn. So the first
        // picture waits for the screen that answers, and is never an empty one. Not for long: a slow start still shows
        // the ground and the bar.
        hold()
        findViewById<View>(android.R.id.content).viewTreeObserver.addOnPreDrawListener {
            SystemClock.uptimeMillis() >= holdUntil || shown && !app.studio.isDeciding
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // A platform that is only slow must not close what the person is working on.
                problem = platform.problem().takeUnless { it == PlatformProblem.STOPPED }
                checked = true
            }
        }
        setContent {
            val now = problem
            // Before the first check, someone else's app could still be what opened this.
            if (now == null && checked) StudioApp(app.studio, onPlace = ::go, onShown = { shown = true })
            else PlatformTheme {
                SideEffect { shown = true }
                Surface(Modifier.fillMaxSize()) { if (now != null) Message("Studio can't open", now.sentence) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The person tapped Make in the platform while a chat was still open here.
        app.studio.again()
        suggest(intent)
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
        intent.getStringExtra(EXTRA_WORDS)?.let(app.studio::suggest)
    }

    override fun onPause() {
        super.onPause()
        // Back on the start screen closes Studio. An idea that still waited there was not wanted.
        if (isFinishing) app.studio.forgetSuggestion()
        // Android keeps a picture of this screen and shows it when the person comes back, before anything here can
        // draw. A chat with nothing left to do gives way to the start then, so no picture of it is kept.
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!app.studio.chatIsOver)
    }

    override fun onStop() {
        super.onStop()
        // Not when the phone is only turned, which makes this screen again as it was.
        if (!isChangingConfigurations) app.studio.left()
    }

    /** Opens one of the platform's places, and only in the real platform. It looks like the same app, so nothing moves. */
    private fun go(place: Place) {
        if (place == Place.MAKE || OtherApp.find(this, Door.PLATFORM_PACKAGE) != OtherApp.TRUSTED) return
        val open = Intent(ACTION_PLACE).setClassName(Door.PLATFORM_PACKAGE, PLATFORM_ACTIVITY)
            .putExtra(EXTRA_PLACE, place.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try {
            startActivity(open, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle())
            still()
        } catch (_: ActivityNotFoundException) {
            problem = PlatformProblem.OUTDATED
        }
    }

    private companion object {
        const val EXTRA_WORDS = "words"
        const val ACTION_PLACE = "dev.miniapp.platform.PLACE"
        const val EXTRA_PLACE = "place"
        const val PLATFORM_ACTIVITY = "dev.miniapp.platform.MainActivity"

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
            if (Build.VERSION.SDK_INT >= 34) setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }.toBundle()
        // The app opens in the platform, which looks like the same app. Nothing slides away.
        startIntentSender(intent.intentSender, null, Intent.FLAG_ACTIVITY_NO_ANIMATION, Intent.FLAG_ACTIVITY_NO_ANIMATION, 0, options)
        still()
    }

    /** Leaves for the platform without the movement of one app giving way to another. */
    private fun still() {
        if (Build.VERSION.SDK_INT < 34) @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    @Composable
    private fun Message(title: String, text: String) = Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Space.L.dp),
        verticalArrangement = Arrangement.spacedBy(Space.L.dp),
    ) {
        Heading(title, style = MaterialTheme.typography.headlineLarge)
        Text(text)
        QuietButton("Close", ::finish)
    }
}
