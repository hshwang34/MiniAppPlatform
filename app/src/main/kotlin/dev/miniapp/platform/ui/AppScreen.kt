package dev.miniapp.platform.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Actor
import dev.miniapp.core.AppSession
import dev.miniapp.core.Gateway
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.Refusal
import dev.miniapp.core.ScreenBridge
import dev.miniapp.design.MainButton
import dev.miniapp.design.Space
import dev.miniapp.platform.PhoneClock
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.web.MiniAppPage
import dev.miniapp.screens.AppScreen as AppFrame
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** @param close ends the session, and whatever else was made for this page. */
class OpenApp(val session: AppSession, val page: MiniAppPage, val close: () -> Unit)

/** Runs one mini-app's page on a screen. */
abstract class PageViewModel : PlatformViewModel() {
    val open = MutableStateFlow<OpenApp?>(null)
    val stopped = MutableStateFlow<String?>(null)

    private var opening: Job? = null

    /**
     * Whether the person can see this screen. Kept here and not only told to the session of the moment: a page that
     * finishes opening after the screen was covered must start hidden, or it could read and ask behind whatever
     * covers it.
     */
    @Volatile private var visible = true

    /** Called with every change, and once before a page is opened. */
    fun shown(now: Boolean) {
        visible = now
        open.value?.session?.let { if (now) it.show() else it.hide() }
    }

    /** @param profile the browser profile, and [host] the web origin. Neither may be shared with another app. */
    class Prepared(val session: AppSession, val folder: File, val profile: String, val host: String, val close: () -> Unit)

    protected abstract suspend fun prepare(id: String): Prepared

    fun open(id: String, activity: Context) {
        close()
        stopped.value = null
        dismissProblem()
        opening = attempt { start(id, activity) }
    }

    private suspend fun start(id: String, activity: Context) {
        val app = prepare(id)
        val page = try {
            MiniAppPage.open(
                context = activity,
                appId = app.profile,
                folder = app.folder,
                hostLabel = app.host,
                handler = ScreenBridge(app.session),
                onStopped = {
                    close()
                    stopped.value = it
                },
                // What that load waited for ends with it, and not only when the next load writes.
                onLoadEnded = app.session::pageLoadEnded,
            )
        } catch (e: Throwable) {
            app.close()
            throw e
        }
        open.value = OpenApp(app.session, page, app.close)
        // Whatever happened to the screen while this was opening. From here on, [shown] finds the session itself.
        // Both run on the main thread, so no change can fall between the two.
        if (!visible) app.session.hide()
        page.load()
    }

    fun close() {
        opening?.cancel()
        val app = open.value ?: return
        open.value = null
        app.close()
        app.page.close()
    }

    override fun onCleared() = close()
}

@HiltViewModel
class AppViewModel @Inject constructor(
    private val gateway: Gateway,
    private val files: DiskAppFiles,
    private val screens: LastScreens,
    @DoorScope private val scope: CoroutineScope,
) : PageViewModel() {
    private var openedAt = 0L

    /** Keeps what the app shows now for its tile. A tile without a picture is fine, so nobody hears if it fails. */
    fun keepPicture() {
        val app = open.value ?: return
        // Before it is drawn, so a change that comes in between makes the picture old.
        val at = PhoneClock.wallMillis()
        val dark = app.page.view.resources.configuration.isNightModeActive
        val picture = app.page.picture() ?: return
        // The screen is about to go.
        val since = openedAt
        scope.launch {
            try {
                val shown = app.session.app
                val now = gateway.app(shown.appId)
                if (now.revision != shown.revision || changedOutside(gateway.activity(shown.appId), since)) return@launch
                screens.keep(app.session.app.appId, dark, at) { picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it) }
            } catch (_: IOException) {
                // The tile stays plain.
            } catch (_: Refusal) {
                // The app is gone.
            }
        }
    }

    override suspend fun prepare(id: String): Prepared {
        openedAt = PhoneClock.wallMillis()
        val session = gateway.openScreen(id)
        return Prepared(session, files.folder(session.app), profile = id, host = id, session::close)
    }
}

/**
 * Whether anything but the page itself has changed the app's data since the page was opened. The page hears of it, but
 * nobody knows whether it draws itself again, so what it shows may be old.
 */
internal fun changedOutside(history: List<ReceiptSummary>, openedAt: Long): Boolean =
    history.any { (it.actor != Actor.TOUCH && it.savedAt >= openedAt) || (it.undoneAt ?: 0) >= openedAt }

/** The app's page, or what went wrong with it. */
@Composable
internal fun Page(model: PageViewModel, id: String) {
    val open by model.open.collectAsStateWithLifecycle()
    val stopped by model.stopped.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val activity = LocalContext.current

    // The page belongs to the activity's context, so it lives only as long as this screen.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(id) {
        // No event comes for the state the screen is in already.
        model.shown(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        model.open(id, activity)
    }
    DisposableEffect(id) { onDispose(model::close) }
    // Covered by another screen or left: the app reads and sends nothing until the person is back. Stopped and not
    // paused, because the platform's own question and Android's lie over the app only while they are answered.
    // The model keeps it, so that it also holds for a page that is still opening.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.shown(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.shown(true) }

    val app = open
    val message = stopped ?: problem
    when {
        message != null -> Column(Modifier.padding(Space.L.dp)) { Failed(message) { model.open(id, activity) } }
        app == null -> CircularProgressIndicator(
            Modifier.padding(Space.L.dp).semantics { contentDescription = "Opening" },
        )
        else -> key(app) {
            val inner by app.page.canGoBack.collectAsStateWithLifecycle()
            BackHandler(inner, app.page::goBack)
            AndroidView(factory = { app.page.view }, modifier = Modifier.fillMaxSize())
        }
    }
}

/** What went wrong, where a screen would otherwise stay empty. */
@Composable
internal fun Failed(message: String, onAgain: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(Space.L.dp)) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    MainButton("Try again", onAgain)
}

@Composable
fun AppScreen(appId: String, navigation: NavController, model: AppViewModel = hiltViewModel()) {
    val open by model.open.collectAsStateWithLifecycle()
    // On the way back, on the way to another screen and when the phone's own home screen comes.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.keepPicture() }
    AppFrame(open?.session?.app?.name.orEmpty(), navigation::back, { navigation.open(AccessRoute(appId)) }) { Page(model, appId) }
}
