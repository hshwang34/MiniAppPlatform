package dev.miniapp.platform.ui.app

import android.content.Context
import dev.miniapp.core.AppSession
import dev.miniapp.core.ScreenBridge
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.web.MiniAppPage
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
    class Prepared(
        val session: AppSession,
        val folder: File,
        val profile: String,
        val host: String,
        val close: () -> Unit,
    )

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
