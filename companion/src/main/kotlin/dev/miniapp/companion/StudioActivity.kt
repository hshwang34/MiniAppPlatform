package dev.miniapp.companion

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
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
    private var checked by mutableStateOf(false)
    private var problem by mutableStateOf<PlatformProblem?>(null)

    private val install = registerForActivityResult(StartActivityForResult()) {
        platform.answered(it.data?.getStringExtra(StudioDoor.EXTRA_ANSWER))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        platform.attach(this)
        enableEdgeToEdge()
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
            if (now == null && checked) StudioApp(app.studio, onExit = ::finish)
            else PlatformTheme {
                Surface(Modifier.fillMaxSize()) { if (now != null) Message("Studio can't open", now.sentence) }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        platform.detach(this, forGood = isFinishing)
    }

    override fun startForAnswer(intent: Intent) = install.launch(intent)

    override fun start(intent: PendingIntent) {
        // From Android 14 on, the platform's screen opens only if this app, which is in front, says so.
        val options = if (Build.VERSION.SDK_INT < 34) null else ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            .toBundle()
        startIntentSender(intent.intentSender, null, 0, 0, 0, options)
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
