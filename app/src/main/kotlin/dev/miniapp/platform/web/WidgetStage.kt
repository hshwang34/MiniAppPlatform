package dev.miniapp.platform.web

import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.LinearLayout
import androidx.annotation.MainThread
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * A display that nobody sees, where one widget page at a time is laid out at the size of its tile and pictured.
 *
 * The picture is read from the display's own frames, as a screen would get them. Copying the page with `View.draw`
 * is simpler, but Chromium calls that way of drawing a WebView deprecated, and it leaves out what the page draws
 * with the graphics chip.
 */
@MainThread
internal class WidgetStage(private val context: Context) {
    private class Made(
        val width: Int,
        val height: Int,
        val dark: Boolean,
        val reader: ImageReader,
        val display: VirtualDisplay,
        val window: Presentation,
        val room: LinearLayout,
        val strip: View,
    )

    private class Wanted(val mark: Int, val next: CancellableContinuation<Bitmap>)

    private val main = Handler(Looper.getMainLooper())
    private var made: Made? = null
    private var wanted: Wanted? = null
    private var number = 0

    /**
     * Makes the display for pictures of this size, in light or dark, unless it is there already.
     *
     * @return what a page for it has to be made with: it carries the display's size, and light or dark.
     * @throws RuntimeException if this phone gives no such display.
     */
    fun prepare(width: Int, height: Int, dark: Boolean): Context {
        made?.let { if (it.width == width && it.height == height && it.dark == dark) return it.window.context }
        release()
        val reader = ImageReader.newInstance(width, height + STRIP, PixelFormat.RGBA_8888, 3)
        var display: VirtualDisplay? = null
        try {
            reader.setOnImageAvailableListener(::look, main)
            // Private to this app: no permission is needed, and nothing else is ever shown on it. The same density
            // as the screen, so the picture has the tile's pixels one to one.
            display = context.getSystemService(DisplayManager::class.java).createVirtualDisplay(
                "widgets",
                width,
                height + STRIP,
                context.resources.displayMetrics.densityDpi,
                reader.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            ) ?: throw IllegalStateException("No display")
            // A page's light or dark follows the theme of the window it is in.
            val window = Presentation(
                context,
                display.display,
                if (dark) android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen
                else android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen,
            )
            val room = LinearLayout(window.context).apply { orientation = LinearLayout.VERTICAL }
            val strip = View(window.context).apply { setBackgroundColor(Color.BLACK) }
            room.addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, STRIP))
            window.setContentView(room)
            window.show()
            return Made(width, height, dark, reader, display, window, room, strip).also { made = it }.window.context
        } catch (e: RuntimeException) {
            display?.release()
            reader.close()
            throw e
        }
    }

    /** Lays the page out above the strip, at exactly the picture's size. */
    fun show(page: WebView) {
        val stage = made ?: return
        page.isVerticalScrollBarEnabled = false
        page.isHorizontalScrollBarEnabled = false
        stage.room.addView(page, 0, LinearLayout.LayoutParams(stage.width, stage.height))
    }

    /**
     * The page as it is now. Now and then the browser says that a page is on the display before anything of it is, and
     * the frame then holds one empty color. No widget looks like that, so it is pictured again, a few times at most.
     */
    suspend fun picture(page: WebView): Bitmap {
        repeat(TRIES) {
            val frame = frame(page)
            if (!frame.isOneColor()) return frame
            delay(PAUSE_MILLIS)
            page.invalidate()
        }
        return frame(page)
    }

    /**
     * The page as it is now, once that has really reached the display.
     *
     * A frame on the display may be older than what the page just drew, or still show the page before this one. So
     * the browser is asked to say when the page as it is now will be in the next frame, and only then a strip below
     * the page gets a color that no earlier frame had. The first frame with that color holds the picture.
     */
    private suspend fun frame(page: WebView): Bitmap = suspendCancellableCoroutine { next ->
        val stage = made
        if (stage == null) {
            next.resumeWithException(IllegalStateException("No display"))
            return@suspendCancellableCoroutine
        }
        // Neighbors differ clearly, and none is the black the strip starts with.
        val n = ++number
        val mark = Color.rgb(32 + (n % 6) * 36, 32 + (n / 6 % 6) * 36, 32 + (n / 36 % 6) * 36)
        val asked = Wanted(mark, next)
        wanted = asked
        next.invokeOnCancellation { main.post { if (wanted === asked) wanted = null } }
        val color = { if (wanted === asked && made === stage) stage.strip.setBackgroundColor(mark) }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.VISUAL_STATE_CALLBACK)) {
            WebViewCompat.postVisualStateCallback(page, n.toLong()) { color() }
        } else {
            // Two frames later is the best guess without it.
            page.postOnAnimation { page.postOnAnimation { color() } }
        }
    }

    /** A new frame is on the display. It counts only if the strip has the color that was asked for. */
    private fun look(from: ImageReader) {
        val stage = made?.takeIf { it.reader === from } ?: return
        val image = try {
            from.acquireLatestImage()
        } catch (_: IllegalStateException) {
            null
        } ?: return
        image.use {
            val asked = wanted ?: return
            val plane = image.planes[0]
            val bytes = plane.buffer
            val at = (stage.height + STRIP / 2) * plane.rowStride + stage.width / 2 * plane.pixelStride
            for (i in 0..2) {
                val want = asked.mark shr (16 - 8 * i) and 0xFF
                if (kotlin.math.abs((bytes.get(at + i).toInt() and 0xFF) - want) > 6) return
            }
            // Rows can be longer than the picture is wide. The strip's rows are left out, so the buffer always has enough.
            val all = Bitmap.createBitmap(plane.rowStride / plane.pixelStride, stage.height, Bitmap.Config.ARGB_8888)
            bytes.rewind()
            all.copyPixelsFromBuffer(bytes)
            val picture = if (all.width == stage.width) all else Bitmap.createBitmap(
                all,
                0,
                0,
                stage.width,
                stage.height,
            )
            wanted = null
            asked.next.resume(picture)
        }
    }

    /** Gives the display up. Nothing of it is left while no widget is drawn. */
    fun release() {
        val stage = made ?: return
        made = null
        // Not a cancellation: whoever waits is still wanted, and hears that this picture failed.
        wanted?.next?.resumeWithException(IllegalStateException("The display was given up"))
        wanted = null
        stage.room.removeAllViews()
        try {
            stage.window.dismiss()
        } catch (_: RuntimeException) {
            // The display went first, and the window with it.
        }
        stage.display.release()
        stage.reader.close()
    }

    private companion object {
        /** The height of the strip below the picture, in pixels. */
        const val STRIP = 16
        const val TRIES = 5
        const val PAUSE_MILLIS = 60L
    }
}

/** Whether nothing at all is drawn on it. Reads one row in eight, which no word or button fits between. */
internal fun Bitmap.isOneColor(): Boolean {
    val first = getPixel(0, 0)
    val row = IntArray(width)
    for (y in 0 until height step 8) {
        getPixels(row, 0, width, 0, y, width, 1)
        if (row.any { it != first }) return false
    }
    return true
}
