package dev.miniapp.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.miniapp.assistant.door.Door
import dev.miniapp.design.PlatformTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Makes this app a choice for the phone's assistant. It does nothing until the panel is opened. */
class AssistantService : VoiceInteractionService()

class PanelService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = PanelSession(this)
}

/** Android requires every assistant to name a speech recognizer. This one always declines. */
class NoRecognizer : RecognitionService() {
    override fun onStartListening(intent: Intent?, callback: Callback) = callback.error(SpeechRecognizer.ERROR_CLIENT)
    override fun onCancel(callback: Callback) = Unit
    override fun onStopListening(callback: Callback) = Unit
}

/** The panel over any app. The conversation lives exactly as long as it is shown. */
class PanelSession(private val service: PanelService) :
    VoiceInteractionSession(service), SavedStateRegistryOwner, PanelActions {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry get() = savedState.savedStateRegistry

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val computer = Computer(service)
    private val conversation = Conversation(
        scope,
        openDoor = { DoorClient(service.applicationContext) },
        lines = { answer -> LiveKitLine(service, answer) },
        askForPass = computer::pass,
        onQuiet = ::hide,
    )

    /** Android tells a panel only about the lock screen, which can come much later than the dark screen. */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = end()
    }
    private var watchesScreen = false

    override fun onCreate() {
        setTheme(R.style.Theme_Assistant_Panel)
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        scope.launch {
            conversation.state.map { it.stage == Stage.WAITING }.distinctUntilChanged().collect(::makeWay)
        }
    }

    override fun onCreateContentView(): View {
        val window = window.window!!
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        return ComposeView(service).apply {
            setContent {
                PlatformTheme {
                    val state by conversation.state.collectAsState()
                    if (state.stage == Stage.WAITING) {
                        WaitingStrip(Modifier.safeDrawingPadding().padding(8.dp))
                    } else {
                        Box(
                            Modifier.fillMaxSize().background(ComposeColor.Black.copy(alpha = 0.32f)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close") { hide() },
                            Alignment.BottomCenter,
                        ) {
                            // Takes the taps that miss a button, so that they don't close the panel.
                            PanelSheet(
                                state, this@PanelSession,
                                Modifier.safeDrawingPadding().imePadding().padding(8.dp)
                                    .clickable(remember { MutableInteractionSource() }, null) {},
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * While the platform's approval screen is open, the window itself becomes a strip at the top. Nothing of
     * this app then lies over the preview or its buttons, and no tap or key can end up here by mistake.
     */
    private fun makeWay(waiting: Boolean) {
        val window = window.window ?: return
        if (waiting) {
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            window.setGravity(Gravity.TOP)
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            window.setGravity(Gravity.FILL)
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        if (!watchesScreen) service.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        watchesScreen = true
        conversation.shown(now())
    }

    /** Nobody may go on listening or reading aloud on a phone that was put away. */
    private fun end() {
        conversation.close()
        hide()
    }

    override fun onLockscreenShown() = end()

    override fun onHide() {
        super.onHide()
        if (watchesScreen) service.unregisterReceiver(screenOff)
        watchesScreen = false
        conversation.close()
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onDestroy() {
        if (watchesScreen) service.unregisterReceiver(screenOff)
        watchesScreen = false
        conversation.close()
        scope.cancel()
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        super.onDestroy()
    }

    override fun type(text: String) = conversation.type(text)
    override fun close() = hide()

    override fun retry() = conversation.start(now())

    private fun now() = Start(
        microphone = service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        locked = service.getSystemService(KeyguardManager::class.java).isKeyguardLocked,
        setUp = computer.isSetUp,
        hears = computer.hears,
    )

    override fun openSetUp() = leaveFor(Intent(service, SetUpActivity::class.java))

    override fun openPlatform() {
        service.packageManager.getLaunchIntentForPackage(Door.PLATFORM_PACKAGE)?.let(::leaveFor)
    }

    private fun leaveFor(intent: Intent) {
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        hide()
    }
}
