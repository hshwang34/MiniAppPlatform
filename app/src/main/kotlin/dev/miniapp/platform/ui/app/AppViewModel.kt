package dev.miniapp.platform.ui.app

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.Actor
import dev.miniapp.core.Gateway
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.Refusal
import dev.miniapp.platform.PhoneClock
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.ui.decode
import dev.miniapp.platform.ui.home.TileFaces
import dev.miniapp.platform.ui.home.lastChange
import java.io.IOException
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
                if (now.revision != shown.revision || changedOutside(gateway.activity(shown.appId), since))
                    return@launch
                screens.keep(
                    app.session.app.appId,
                    look.isNightModeActive,
                    at,
                    (look.fontScale * NORMAL_TEXT).roundToInt(),
                ) {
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
        screens.find(appId, dark, lastChange(app, gateway.activity(appId)), textSize)?.takeIf {
            it.exact
        }?.let { decode { it.file.inputStream() } }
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

/** A picture this new is not taken once more. */
private const val ASKED_AGAIN_MILLIS = 1000L
