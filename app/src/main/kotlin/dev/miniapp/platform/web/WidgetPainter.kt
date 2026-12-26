package dev.miniapp.platform.web

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.MainThread
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Refusal
import dev.miniapp.core.WidgetCall
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.data.WidgetPictures
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

/**
 * Draws the pictures that tiles show for apps with a widget: the app's own `widget.html`, opened on a display nobody
 * sees, with the app's saved items to read and nothing else.
 *
 * It runs in the app's own process, and the widget's code in the browser's, which is ended after each picture. A
 * widget's page is a mini-app page like any other, so every rule of those holds, and there is still only one page at
 * a time: drawing waits while an app or a tool runs, and stops at once when one starts.
 */
@Singleton
@MainThread
class WidgetPainter @Inject constructor(
    @ApplicationContext context: Context,
    private val gateway: Gateway,
    private val files: DiskAppFiles,
    private val pictures: WidgetPictures,
) {
    private val stage = WidgetStage(context)
    private val queue = WidgetQueue(
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), MiniAppPage.free, ::draw,
        keep = { key, drawn -> pictures.keep(key, drawn.label, drawn.write) },
        rest = stage::release,
    )

    /** Changes whenever a widget is stopped or may be tried again. */
    val stopped: StateFlow<*> get() = queue.stopped

    fun isStopped(key: WidgetKey) = queue.isStopped(key)

    /** @param first true for what the person just changed. */
    fun request(key: WidgetKey, first: Boolean = false) = queue.request(key, first)

    fun keepOnly(appIds: Set<String>) = queue.keepOnly(appIds)

    /** Whether the app's package holds a widget. There is nothing else that says so. */
    fun hasWidget(app: InstalledApp): Boolean = File(files.folder(app), MiniAppPage.WIDGET_FILE).isFile

    private suspend fun draw(key: WidgetKey): Drawing {
        val session = try {
            gateway.openTile(key.appId)
        } catch (_: Refusal) {
            return Drawing.Gone
        }
        val app = session.app
        val call = WidgetCall(session)
        val ended = CompletableDeferred<PageStop>()
        var page: MiniAppPage? = null
        try {
            // The picture would be of another version than it is kept for.
            if (app.revision != key.revision) return Drawing.Gone
            val on = try {
                stage.prepare(key.width, key.height, key.dark)
            } catch (_: RuntimeException) {
                return Drawing.Refused
            }
            page = try {
                MiniAppPage.openWidget(
                    on, app.appId, files.folder(app),
                    // A new origin every time, as for a tool: nothing a widget leaves behind reaches the app's screen.
                    hostLabel = "widget-" + UUID.randomUUID(),
                    handler = call,
                    size = if (key.wide) "wide" else "small",
                    onEnded = { ended.complete(it) },
                )
            } catch (_: Refusal) {
                return Drawing.Refused
            } ?: return Drawing.GaveWay
            stage.show(page.view)
            page.load()
            val said = unless(ended) { call.awaitDrawn() } ?: return after(ended.await())
            if (said.failed) return Drawing.Failed
            val picture = unless(ended) { stage.picture(page.view) } ?: return after(ended.await())
            return Drawing.Drawn(said.label) { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            session.close()
            // Until its process has ended, so the next one finds no page. Also when time ran out.
            withContext(NonCancellable) { page?.closeAndWait() }
        }
    }

    /** Null if the page ended first. */
    private suspend fun <T : Any> unless(ended: Deferred<PageStop>, block: suspend () -> T): T? = coroutineScope {
        val work = async { block() }
        select {
            ended.onAwait {
                work.cancel()
                null
            }
            work.onAwait { it }
        }
    }

    private fun after(stop: PageStop): Drawing = when (stop) {
        PageStop.GAVE_WAY -> Drawing.GaveWay
        PageStop.REMOVED -> Drawing.Gone
        PageStop.STOPPED, PageStop.CRASHED -> Drawing.Failed
    }
}
