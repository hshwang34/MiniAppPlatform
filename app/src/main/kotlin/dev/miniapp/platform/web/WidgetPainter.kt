package dev.miniapp.platform.web

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.annotation.MainThread
import androidx.core.graphics.applyCanvas
import androidx.core.graphics.createBitmap
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.AppSession
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Pressed
import dev.miniapp.core.Refusal
import dev.miniapp.core.WidgetCall
import dev.miniapp.core.WidgetPiece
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * A press of a button on a widget runs here too, because it is the same page: see [press].
 *
 * It runs in the app's own process, and the widget's code in the browser's, which is ended after each picture. A
 * widget's page is a mini-app page like any other, so every rule of those holds, and there is still only one page at
 * a time: drawing waits while an app or a tool runs, and stops at once when one starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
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
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        MiniAppPage.free,
        ::draw,
        keep = { key, drawn -> pictures.keep(key, drawn.facts, drawn.write) },
        rest = stage::release,
    )

    /** Changes whenever a widget is stopped or may be tried again. */
    val stopped: StateFlow<*> get() = queue.stopped

    fun isStopped(key: WidgetKey) = queue.isStopped(key)

    /** @param first true for what the person just changed. */
    fun request(key: WidgetKey, first: Boolean = false) = queue.request(key, first)

    /**
     * The person pressed the button called [name] on the widget of [key]. The app's own code for it runs, everything
     * it changes is saved at once as the person's change, and the widget is drawn anew.
     */
    suspend fun press(key: WidgetKey, name: String): Pressed = queue.press(key, name).outcome.await()

    fun keepOnly(appIds: Set<String>) = queue.keepOnly(appIds)

    /** Whether the app's package holds a widget. There is nothing else that says so. */
    fun hasWidget(app: InstalledApp): Boolean = File(files.folder(app), MiniAppPage.WIDGET_FILE).isFile

    private suspend fun draw(key: WidgetKey, press: WidgetPress?): Drawing {
        val session = try {
            if (press == null) gateway.openTile(key.appId) else gateway.openPress(key.appId)
        } catch (_: Refusal) {
            return Drawing.Gone
        }
        val app = session.app
        // The picture after a press is of what is saved then. Read before the page reads, so it is never too new.
        var stamp = key.stamp
        val call =
            WidgetCall(
                session,
                if (press == null) null else ({ save(session, press).also { stamp = gateway.tileStamp(key.appId) } }),
            )
        // At once, so the person hears of it before the picture is there, and also if the page ends right after it.
        call.pressed.invokeOnCompletion { if (it == null) press?.outcome?.complete(call.pressed.getCompleted()) }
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
                    on,
                    app.appId,
                    files.folder(app),
                    // A new origin every time, as for a tool: nothing a widget leaves behind reaches the app's screen.
                    hostLabel = "widget-" + UUID.randomUUID(),
                    handler = call,
                    size = if (key.wide) "wide" else "small",
                    press = press?.name,
                    onEnded = { ended.complete(it) },
                )
            } catch (_: Refusal) {
                return Drawing.Refused
            } ?: return Drawing.GaveWay
            stage.show(page.view)
            page.load()
            if (press != null && unless(ended) { call.pressed.await() } == null) return after(ended.await())
            val said = unless(ended) { call.awaitDrawn() } ?: return after(ended.await())
            if (said.failed) return Drawing.Failed
            val picture = unless(ended) { stage.picture(page.view) } ?: return after(ended.await())
            val shown = picture.cutTo(said.facts.pieces)
            return Drawing.Drawn(said.facts, key.copy(stamp = stamp)) {
                shown.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            session.close()
            // Until its process has ended, so the next one finds no page. Also when time ran out.
            withContext(NonCancellable) { page?.closeAndWait() }
        }
    }

    /** What is saved is also reported, even if the drawing ends at that moment. */
    private suspend fun save(session: AppSession, press: WidgetPress): Boolean = withContext(NonCancellable) {
        gateway.savePress(session).also { if (it) press.outcome.complete(Pressed.SAVED) }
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

/**
 * Only the [pieces] of the picture, with nothing between them. The whole picture if there are none.
 * Each is cut one pixel inside its edge, where the page had mixed the piece with the ground behind it.
 */
internal fun Bitmap.cutTo(pieces: List<WidgetPiece>): Bitmap {
    if (pieces.isEmpty()) return this
    val shape = Path()
    for (piece in pieces) {
        val wide = piece.width * width - 2
        val high = piece.height * height - 2
        if (wide <= 0 || high <= 0) continue
        val left = piece.left * width + 1
        val top = piece.top * height + 1
        val corner = piece.round * minOf(wide, high) / 2
        shape.addRoundRect(left, top, left + wide, top + high, corner, corner, Path.Direction.CW)
    }
    val ink =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(this@cutTo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
    return createBitmap(width, height).applyCanvas { drawPath(shape, ink) }
}
