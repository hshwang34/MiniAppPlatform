package dev.miniapp.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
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
import dev.miniapp.screens.MainLook
import dev.miniapp.screens.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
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
    private val chosen = Chosen(service)
    private val notices = Notices(scope, { DoorClient(service.applicationContext) }, ::atLeast)
    private val conversation = Conversation(
        scope,
        openDoor = { DoorClient(service.applicationContext) },
        lines = { answer -> LiveKitLine(service, answer) },
        askForPass = computer::pass,
        notices = notices,
        onQuiet = ::leave,
    )

    /** The panel is closed, and only the notice is left. Everything else on the screen belongs to the app behind. */
    private var noticeOnly by mutableStateOf(false)
    private var opened by mutableIntStateOf(0)
    private val noticePlace = Rect()

    private val noticeActions = object : NoticeActions {
        override fun undo() = notices.undo()
        override fun dismiss() = notices.dismiss()
        override fun hold(yes: Boolean) = notices.hold(yes)
        override fun openHistory() {
            leaveFor(Intent(Door.ACTION_ACTIVITY).setClassName(Door.PLATFORM_PACKAGE, Door.MAIN_CLASS))
            notices.dismiss()
        }
    }

    /** Android tells a panel only about the lock screen, which can come much later than the dark screen. */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = end()
    }
    private var watchesScreen = false

    override fun onCreate() {
        setTheme(R.style.Theme_Assistant_Panel)
        super.onCreate()
        savedState.performRestore(null)
        scope.launch {
            combine(notices.shown, notices.undoing) { shown, undoing -> shown == null && !undoing }
                .collect { over -> if (over && noticeOnly) hide() }
        }
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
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
                PlatformTheme { MainLook {
                    val state by conversation.state.collectAsState()
                    val notice by notices.shown.collectAsState()
                    if (noticeOnly) Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), Alignment.BottomCenter) {
                        notice?.let {
                            NoticeCard(it, noticeActions, Modifier.onGloballyPositioned { card ->
                                card.boundsInWindow().let { at ->
                                    noticePlace.set(at.left.toInt(), at.top.toInt(), at.right.toInt(), at.bottom.toInt())
                                }
                            })
                        }
                    } else Box(
                        Modifier.fillMaxSize().background(ComposeColor.Black.copy(alpha = 0.32f))
                            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close") { leave() },
                        Alignment.BottomCenter,
                    ) {
                        // Takes the taps that miss a button, so that they don't close the panel.
                        PanelSheet(
                            state, this@PanelSession,
                            Modifier.safeDrawingPadding().imePadding().padding(8.dp)
                                .clickable(remember { MutableInteractionSource() }, null) {},
                            opened,
                        ) { notice?.let { NoticeCard(it, noticeActions) } }
                    }
                } }
            }
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        if (!watchesScreen) service.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        watchesScreen = true
        onlyNotice(false)
        opened++
        conversation.shown(now())
    }

    /**
     * Closes the panel. A notice that is still up stays, in this same window. It needs no permission to draw over
     * other apps, but Android takes the window away when the phone is locked or another assistant is chosen. The
     * platform's notification is still there then.
     */
    private fun leave() {
        conversation.close()
        if (notices.shown.value == null && !notices.undoing.value) hide() else onlyNotice(true)
    }

    private fun onlyNotice(yes: Boolean) {
        noticeOnly = yes
        val window = window.window ?: return
        // Below the status bar, so that the app behind goes on choosing the colour of its icons. Not only as high as
        // the notice, because such a window does not come down again when the keyboard goes.
        window.setGravity(Gravity.BOTTOM)
        window.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            if (yes) heightBelowStatusBar() else WindowManager.LayoutParams.MATCH_PARENT,
        )
        // The keyboard and the back gesture go to the app behind.
        if (yes) window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    }

    private fun heightBelowStatusBar(): Int {
        val screen = service.getSystemService(WindowManager::class.java).maximumWindowMetrics
        return screen.bounds.height() - screen.windowInsets.getInsets(WindowInsets.Type.statusBars()).top
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (!noticeOnly) return
        outInsets.contentInsets.setEmpty()
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        if (notices.shown.value == null) outInsets.touchableRegion.setEmpty()
        else outInsets.touchableRegion.set(noticePlace)
    }

    override fun onBackPressed() = leave()

    /** For example when the person goes to the home screen. */
    override fun onCloseSystemDialogs() {
        if (!noticeOnly) leave()
    }

    /** Android's own setting for how long messages with buttons stay, and no limit with a screen reader. */
    private fun atLeast(millis: Long): Long? {
        val help = service.getSystemService(AccessibilityManager::class.java)
        if (help.isTouchExplorationEnabled) return null
        val kinds = AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
        return help.getRecommendedTimeoutMillis(millis.toInt(), kinds).toLong()
    }

    /** Nobody may go on listening or reading aloud on a phone that was put away. */
    private fun end() {
        notices.clear()
        conversation.close()
        hide()
    }

    override fun onLockscreenShown() = end()

    override fun onHide() {
        super.onHide()
        if (watchesScreen) service.unregisterReceiver(screenOff)
        watchesScreen = false
        conversation.close()
        noticeOnly = false
        notices.clear()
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
    override fun close() = leave()

    override fun retry() = conversation.start(now())

    private fun now() = Start(
        microphone = service.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        locked = service.getSystemService(KeyguardManager::class.java).isKeyguardLocked,
        setUp = computer.isSetUp,
        hears = computer.hears,
        chosen = chosen.who,
    )

    override fun openSetUp() = leaveFor(Intent(service, SetUpActivity::class.java))

    override fun openPlatform() {
        service.packageManager.getLaunchIntentForPackage(Door.PLATFORM_PACKAGE)?.let(::leaveFor)
    }

    override fun openAccess() = leaveFor(
        Intent(Door.ACTION_PLACE).setClassName(Door.PLATFORM_PACKAGE, Door.MAIN_CLASS).putExtra(Door.EXTRA_PLACE, Place.YOU.name),
    )

    private fun leaveFor(intent: Intent) {
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        leave()
    }
}
