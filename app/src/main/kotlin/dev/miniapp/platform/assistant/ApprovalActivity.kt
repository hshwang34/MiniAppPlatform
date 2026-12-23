package dev.miniapp.platform.assistant

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dagger.hilt.android.AndroidEntryPoint
import dev.miniapp.core.PendingChange
import dev.miniapp.platform.ui.ChangeWords
import dev.miniapp.platform.ui.ConfirmSheet
import dev.miniapp.platform.ui.PlatformTheme
import dev.miniapp.platform.ui.SmallButton
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Shows a change that the assistant proposed, over whatever app is open. No other app can start it, and it
 * takes nothing from its intent.
 */
@AndroidEntryPoint
class ApprovalActivity : ComponentActivity() {
    @Inject lateinit var door: AssistantDoor
    @Inject @DoorScope lateinit var scope: CoroutineScope

    /** Kept after the decision, so that an expired change can say so instead of vanishing. */
    private var change by mutableStateOf<PendingChange?>(null)
    private var problem by mutableStateOf<String?>(null)
    private var deciding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Nothing may be drawn over the preview or its buttons by another app.
        window.setHideOverlayWindows(true)
        change = door.waiting.value ?: return finish()
        setContent {
            PlatformTheme {
                val message = problem
                if (message != null) {
                    AlertDialog(
                        onDismissRequest = ::finish,
                        title = { Text("Nothing was saved") },
                        text = { Text(message) },
                        confirmButton = { SmallButton("Close", ::finish) },
                    )
                } else {
                    change?.let { ConfirmSheet(it, onConfirm = { approve(it) }, onCancel = ::leave) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        change?.let { door.shown(it.changeId) }
    }

    /** A new change arrived while the last one was still shown as expired. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        change = door.waiting.value ?: change
        problem = null
        deciding = false
    }

    private fun approve(asked: PendingChange) {
        if (deciding) return
        deciding = true
        scope.launch {
            val refused = door.approve(asked.changeId)
            runOnUiThread {
                if (refused != null) {
                    problem = refused
                    deciding = false
                } else {
                    // Also tells the person when the assistant is no longer there to say it.
                    Toast.makeText(applicationContext, ChangeWords(asked).done, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
        }
    }

    private fun leave() {
        decline()
        finish()
    }

    private fun decline() {
        val asked = change ?: return
        if (!deciding) scope.launch { door.leave(asked.changeId) }
    }

    /** Going home, opening another app or turning the screen off all count as no. */
    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        decline()
        if (!deciding) finish()
    }
}
