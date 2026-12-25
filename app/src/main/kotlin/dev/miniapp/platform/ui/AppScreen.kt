package dev.miniapp.platform.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Actor
import dev.miniapp.core.AppSession
import dev.miniapp.core.Gateway
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.Refusal
import dev.miniapp.core.ScreenBridge
import dev.miniapp.design.LocalPlatformColors
import dev.miniapp.design.MainButton
import dev.miniapp.design.Motion
import dev.miniapp.design.MotionMillis
import dev.miniapp.design.Space
import dev.miniapp.design.Support
import dev.miniapp.platform.PhoneClock
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.web.MiniAppPage
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.AppScreen as AppFrame
import dev.miniapp.screens.Tally
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
    internal val faces: TileFaces,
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

    /** The app's name, known before its page is open, so the title doesn't arrive late. */
    val name = MutableStateFlow("")

    fun known(appId: String) = viewModelScope.launch {
        try {
            name.value = gateway.app(appId).name
        } catch (_: Refusal) {
            // The app is gone, and opening it says so.
        }
    }

    /** What the app showed when the person left it, to look at while it opens. Null if something has changed since. */
    internal suspend fun lastPicture(appId: String, dark: Boolean): ImageBitmap? = try {
        val app = gateway.app(appId)
        decode { screens.find(appId, dark, lastChange(app, gateway.activity(appId)))?.inputStream() }
    } catch (_: Refusal) {
        null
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

/**
 * The app's page, or what went wrong with it. Until the page has something to show, [waiting] stands in its place on a
 * calm sheet, and then fades away over the page. Nothing spins. Only an app that takes long says that it is opening.
 *
 * @param arriving true while the screen still grows out of its tile. The page is then left out of the picture and
 * [waiting] stays: a page that has just been made can't be drawn at another size, and paints over what is around it.
 * It joins the picture a moment after the screen stands still, under [waiting], which leaves a moment after that.
 * @param onGround tells the color at the page's lower edge once it shows something, for what lies below the page.
 */
@Composable
internal fun Page(model: PageViewModel, id: String, arriving: Boolean = false, onGround: (Color?) -> Unit = {}, waiting: @Composable () -> Unit = {}) {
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
    if (message != null) return Column(Modifier.padding(Space.L.dp)) { Failed(message) { model.open(id, activity) } }
    Box(Modifier.fillMaxSize()) {
        var ready by remember(app) { mutableStateOf(false) }
        // The page is in the picture from [settled] on, and has been for a few frames once it is [steady]. Its first
        // frame at full size is never seen that way: it can be empty, or lie over the bar.
        var settled by remember(app) { mutableStateOf(false) }
        var steady by remember(app) { mutableStateOf(false) }
        LaunchedEffect(app, arriving) {
            settled = false
            steady = false
            if (arriving) return@LaunchedEffect
            repeat(SETTLE_FRAMES) { withFrameNanos { } }
            settled = true
            repeat(SETTLE_FRAMES) { withFrameNanos { } }
            steady = true
        }
        val drawn = ready && steady
        val dark = isSystemInDarkTheme()
        val ground by rememberUpdatedState(onGround)
        if (app != null) key(app) {
            val inner by app.page.canGoBack.collectAsStateWithLifecycle()
            BackHandler(inner, app.page::goBack)
            // Laid out and able to take a tap from the start, and only left out of the picture.
            AndroidView(factory = { app.page.view }, modifier = Modifier.fillMaxSize().drawWithContent { if (settled) drawContent() })
            LaunchedEffect(Unit) {
                // A page that never says so is shown all the same.
                withTimeoutOrNull(SHOWN_ANYWAY_MILLIS) { app.page.drawn.first { it } }
                ready = true
            }
            // A page follows light and dark by itself, so its color is looked at again.
            LaunchedEffect(drawn, dark) {
                if (!drawn) return@LaunchedEffect
                // After the frame in which the page first shows.
                delay(MotionMillis.MOVE.toLong())
                ground(app.page.edgeColor()?.let(::Color))
            }
        }
        DisposableEffect(app) { onDispose { ground(null) } }
        // It lies over the page and fades away. The page itself is never faded, so it draws from its first moment.
        val cover by animateFloatAsState(if (drawn) 0f else 1f, Motion.move(), label = "opening")
        if (cover > 0f) Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = cover }.background(LocalPlatformColors.current.sheetInset)
                .semantics { if (!drawn) contentDescription = "Opening" },
        ) {
            waiting()
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                delay(SLOW_MILLIS)
                slow = true
            }
            if (slow && !drawn) Support("Opening…", Modifier.align(Alignment.BottomCenter).padding(Space.XL.dp))
        }
    }
}

/** From here on, a wait is said in words. */
private const val SLOW_MILLIS = 1000L
private const val SHOWN_ANYWAY_MILLIS = 3000L
private const val SETTLE_FRAMES = 2

/** What went wrong, where a screen would otherwise stay empty. */
@Composable
internal fun Failed(message: String, onAgain: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(Space.L.dp)) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    MainButton("Try again", onAgain)
}

/**
 * @param modifier where the screen takes the bounds that it shares with its tile on Home.
 * @param arriving true while it still grows out of that tile.
 */
@Composable
fun AppScreen(appId: String, navigation: NavController, modifier: Modifier = Modifier, arriving: Boolean = false, model: AppViewModel = hiltViewModel()) {
    val open by model.open.collectAsStateWithLifecycle()
    // What its tile said, before the first frame, so the bar never stands empty while the screen grows.
    val told = remember(appId) { model.faces.name(appId).orEmpty() }
    val name by model.name.collectAsStateWithLifecycle()
    LaunchedEffect(appId) { model.known(appId) }
    // On the way back, on the way to another screen and when the phone's own home screen comes.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.keepPicture() }
    // What the page ends in goes on under the phone's gesture area. Until that is known, it is the sheet it opens on.
    var ground by remember { mutableStateOf<Color?>(null) }
    val below by animateColorAsState(ground ?: LocalPlatformColors.current.sheetInset, Motion.move(), label = "below")
    Box(modifier.fillMaxSize()) {
        AppFrame(open?.session?.app?.name ?: name.ifEmpty { told }, navigation::back, { navigation.open(AccessRoute(appId)) }, below) {
            Page(model, appId, arriving, { ground = it }) {
                // What its tile shows, from the first frame and over the whole page, so the tile seems to open.
                val last by shownPicture(appId, now = { model.faces.picture(appId, it) }) { model.lastPicture(appId, it) }
                when (val now = last) {
                    is Shown.Bitmap -> AppPicture(now.image)
                    // A tile without a picture shows what is counted, and so does this.
                    Shown.None, Shown.Loading -> model.faces.savedItems(appId)?.let { Tally(it) }
                }
            }
        }
    }
}
