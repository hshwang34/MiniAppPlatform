package dev.miniapp.platform.ui.app

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowCompat
import androidx.compose.ui.graphics.luminance
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.currentBackStackEntryAsState
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.ui.AccessRoute
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.TileFaces
import dev.miniapp.platform.ui.decode
import dev.miniapp.platform.ui.home.lastChange
import dev.miniapp.platform.ui.motionOff
import kotlin.math.roundToInt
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** @param close ends the session, and whatever else was made for this page. */
class OpenApp(val session: AppSession, val page: MiniAppPage, val close: () -> Unit)

/** Runs one mini-app's page on a screen. */
abstract class PageViewModel : PlatformViewModel() {
    private val _open = MutableStateFlow<OpenApp?>(null)
    val open: StateFlow<OpenApp?> = _open.asStateFlow()
    private val _stopped = MutableStateFlow<String?>(null)
    val stopped: StateFlow<String?> = _stopped.asStateFlow()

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
        val app = open.value ?: return
        if (now) app.session.show() else app.session.hide()
        app.page.away = !now
    }

    /** @param profile the browser profile, and [host] the web origin. Neither may be shared with another app. */
    class Prepared(val session: AppSession, val folder: File, val profile: String, val host: String, val close: () -> Unit)

    protected abstract suspend fun prepare(id: String): Prepared

    fun open(id: String, activity: Context) {
        close()
        _stopped.value = null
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
                    _stopped.value = it
                },
                // What that load waited for ends with it, and not only when the next load writes.
                onLoadEnded = app.session::pageLoadEnded,
            )
        } catch (e: Throwable) {
            app.close()
            throw e
        }
        _open.value = OpenApp(app.session, page, app.close)
        // Whatever happened to the screen while this was opening. From here on, [shown] finds the session itself.
        // Both run on the main thread, so no change can fall between the two.
        if (!visible) {
            app.session.hide()
            page.away = true
        }
        page.load()
    }

    fun close() {
        opening?.cancel()
        val app = open.value ?: return
        _open.value = null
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

    private var kept: ImageBitmap? = null
    private var keptAt = 0L

    /**
     * Keeps what the app shows now for its tile. A tile without a picture is fine, so nobody hears if it fails.
     *
     * @return all of what the page shows now, to stand in for the page while the screen goes. Null if it shows nothing.
     */
    fun keepPicture(): ImageBitmap? {
        val app = open.value ?: return null
        // Before it is drawn, so a change that comes in between makes the picture old.
        val at = PhoneClock.wallMillis()
        // Leaving a screen asks twice in a row: when it starts to go, and when it has stopped.
        kept?.let { if (at - keptAt in 0..<ASKED_AGAIN_MILLIS) return it }
        val look = app.page.view.resources.configuration
        val whole = app.page.picture(whole = true) ?: return null
        // The tile shows its top.
        val picture = Bitmap.createBitmap(whole, 0, 0, whole.width, minOf(whole.width, whole.height))
        faces.leave(app.session.app.appId, picture.asImageBitmap())
        // The screen is about to go.
        val since = openedAt
        scope.launch {
            try {
                val shown = app.session.app
                val now = gateway.app(shown.appId)
                if (now.revision != shown.revision || changedOutside(gateway.activity(shown.appId), since)) return@launch
                screens.keep(app.session.app.appId, look.isNightModeActive, at, (look.fontScale * NORMAL_TEXT).roundToInt()) {
                    picture.compress(Bitmap.CompressFormat.WEBP_LOSSY, 88, it)
                }
            } catch (_: IOException) {
                // The tile stays plain.
            } catch (_: Refusal) {
                // The app is gone.
            }
        }
        keptAt = at
        return whole.asImageBitmap().also { kept = it }
    }

    override fun onCleared() {
        kept = null
        super.onCleared()
    }

    private val _name = MutableStateFlow("")
    /** The app's name, known before its page is open, so the title doesn't arrive late. */
    val name: StateFlow<String> = _name.asStateFlow()

    fun known(appId: String) = viewModelScope.launch {
        try {
            _name.value = gateway.app(appId).name
        } catch (_: Refusal) {
            // The app is gone, and opening it says so.
        }
    }

    /**
     * What the app showed when the person left it, to look at while it opens. Null if something has changed since, and
     * if the page would look different now: only a picture that the page will look just like can stand in for it.
     */
    internal suspend fun lastPicture(appId: String, dark: Boolean, textSize: Int): ImageBitmap? = try {
        val app = gateway.app(appId)
        screens.find(appId, dark, lastChange(app, gateway.activity(appId)), textSize)?.takeIf { it.exact }?.let { decode { it.file.inputStream() } }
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
 * The page is in the picture from its first moment, under [waiting], also while the screen still grows out of its
 * tile. So it shows as soon as it has drawn itself, and nothing else is waited for.
 *
 * @param onGround tells the colors at the page's upper and lower edge once it shows something, for what lies around it.
 * @param moving true while the screen grows out of its tile or shrinks back into it. Then only [waiting] is seen, so
 * the page and a picture of it never show through each other, and the two change places once the screen stands.
 */
@Composable
internal fun Page(model: PageViewModel, id: String, onGround: (top: Color?, bottom: Color?) -> Unit = { _, _ -> }, moving: Boolean = false, waiting: @Composable () -> Unit = {}) {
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
        val drawn = ready
        val dark = isSystemInDarkTheme()
        val ground by rememberUpdatedState(onGround)
        if (app != null) key(app) {
            val inner by app.page.canGoBack.collectAsStateWithLifecycle()
            BackHandler(inner, app.page::goBack)
            // Laid out and able to take a tap from the start, and only left out of the picture. Clipped, because a
            // page with nothing to show yet fills whatever it is allowed to paint on with its own color, and here
            // nothing else keeps it off the clock's place above and the strip below.
            AndroidView(factory = { app.page.view }, modifier = Modifier.fillMaxSize().clipToBounds())
            LaunchedEffect(Unit) {
                // A page that never says so is shown all the same.
                withTimeoutOrNull(SHOWN_ANYWAY_MILLIS) { app.page.drawn.first { it } }
                ready = true
            }
            // A page follows light and dark by itself, and its inner screens can have a color of their own, so its
            // colors are looked at again.
            LaunchedEffect(drawn, dark, inner) {
                if (!drawn) return@LaunchedEffect
                // At once, so the strips around the page change together with it. And once more, because a page
                // takes a moment to follow a change of light and dark.
                app.page.edgeColor(top = false)?.let { ground(app.page.edgeColor(top = true)?.let(::Color), Color(it)) }
                delay(MotionMillis.MOVE.toLong())
                ground(app.page.edgeColor(top = true)?.let(::Color), app.page.edgeColor(top = false)?.let(::Color))
            }
        }
        DisposableEffect(app) { onDispose { ground(null, null) } }
        // It lies over the page and fades away. The page itself is never faded, so it draws from its first moment.
        // It is back at once when the screen starts to go. With animations turned off in Android nothing fades.
        val still = motionOff()
        val seen = drawn && !moving
        val fade = remember(app) { Animatable(1f) }
        LaunchedEffect(seen, still) { if (seen && !still) fade.animateTo(0f, Motion.move()) else fade.snapTo(if (seen) 0f else 1f) }
        val cover = if (seen) fade.value else 1f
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

/** A picture this new is not taken once more. */
private const val ASKED_AGAIN_MILLIS = 1000L

/** From here on, a wait is said in words. */
private const val SLOW_MILLIS = 1000L
private const val SHOWN_ANYWAY_MILLIS = 3000L

/** What went wrong, where a screen would otherwise stay empty. */
@Composable
internal fun Failed(message: String, onAgain: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(Space.L.dp)) {
    Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    MainButton("Try again", onAgain)
}

/** How the screen comes and goes. The default is a screen that is simply there. */
class AppArrival(
    /** The screen's own way in and out, or null if nothing moves. */
    val visible: AnimatedVisibilityScope? = null,
    /** True the first time it opens from its tile on Home. It then grows out of the tile. */
    val fromTile: Boolean = false,
    /** True while its tile on Home is what Back leads to. It then shrinks into the tile. */
    val toTile: Boolean = false,
)

/**
 * The tile and the screen share one picture, and only that is seen while one becomes the other. The tile has it at
 * its very top, so the screen starts there too and lets it come down below the clock while it grows. Once it
 * stands, the page takes the picture's place where it is. On the way back a new picture takes the page's place first.
 *
 * @param modifier where the screen takes the bounds that it shares with its tile on Home.
 */
@Composable
fun AppScreen(appId: String, navigation: NavController, modifier: Modifier = Modifier, arrival: AppArrival = AppArrival(), model: AppViewModel = hiltViewModel()) {
    val open by model.open.collectAsStateWithLifecycle()
    // What its tile said, before the first frame, so a screen reader can say it at once.
    val told = remember(appId) { model.faces.name(appId).orEmpty() }
    val name by model.name.collectAsStateWithLifecycle()
    LaunchedEffect(appId) { model.known(appId) }
    // On the way to another screen and when the phone's own home screen comes.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.keepPicture() }
    // What the page starts and ends in goes on behind the clock and under the phone's gesture area. Until that is
    // known, it is the sheet it opens on.
    var top by remember { mutableStateOf<Color?>(null) }
    var ground by remember { mutableStateOf<Color?>(null) }
    val above by animateColorAsState(top ?: LocalPlatformColors.current.sheetInset, Motion.move(), label = "above")
    val below by animateColorAsState(ground ?: LocalPlatformColors.current.sheetInset, Motion.move(), label = "below")
    val transition = arrival.visible?.transition
    // A screen further in lies over this one. Nothing shrinks then.
    val further = navigation.currentBackStackEntryAsState().value?.destination?.hasRoute<AccessRoute>() == true
    val growing = arrival.fromTile && transition != null && transition.currentState == EnterExitState.PreEnter
    val shrinking = arrival.toTile && !further && transition?.targetState == EnterExitState.PostExit
    // The same spring as the bounds, so the page is in its place exactly when the screen is whole.
    val grown = transition?.animateFloat({ Motion.settle() }, "grown") {
        when (it) {
            EnterExitState.PreEnter -> if (arrival.fromTile) 0f else 1f
            EnterExitState.Visible -> 1f
            EnterExitState.PostExit -> if (arrival.toTile && !further) 0f else 1f
        }
    }
    // The clock can be read on the app's own color while the app has the whole screen.
    if (!shrinking && !further) top?.let { ClockOn(it) }
    // What the page shows when the screen starts to go, in the same frame, so the page is never seen shrinking.
    val left = remember(shrinking) { if (shrinking) model.keepPicture() else null }
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    // What its tile shows, from the first frame, so the tile seems to open. Only if the page will look just like it:
    // otherwise the screen grows as a plain sheet, and nothing has to change places that doesn't fit.
    val last by produceState(if (arrival.fromTile) model.faces.exact(appId) else null, appId, dark, textSize) {
        model.lastPicture(appId, dark, textSize)?.let { value = it }
    }
    Box(modifier.fillMaxSize()) {
        AppFrame(open?.session?.app?.name ?: name.ifEmpty { told }, above, below, grown = { grown?.value ?: 1f }) {
            Page(model, appId, { start, end -> top = start; ground = end }, growing || shrinking) { (if (shrinking) left else last)?.let { AppPicture(it) } }
        }
    }
}

/** Dark signs in Android's status bar on a light color and light ones on a dark color. Afterwards they are as they were. */
@Composable
internal fun ClockOn(color: Color) {
    val window = LocalActivity.current?.window ?: return
    val light = color.luminance() > 0.4f
    DisposableEffect(window, light) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val before = bars.isAppearanceLightStatusBars
        bars.isAppearanceLightStatusBars = light
        onDispose { bars.isAppearanceLightStatusBars = before }
    }
}
