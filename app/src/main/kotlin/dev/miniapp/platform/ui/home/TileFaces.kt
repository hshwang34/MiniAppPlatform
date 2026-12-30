package dev.miniapp.platform.ui.home

import android.os.SystemClock
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.ImageBitmap
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * An app's last picture on its tile.
 *
 * @property exact false if the app's page would look different now, in light or dark or in its text size. What the
 * picture shows is still true.
 */
internal class TilePicture(val image: ImageBitmap, val exact: Boolean)

/**
 * What each tile on Home shows now. An app's screen opens on the same picture from its first frame, so the tile seems
 * to open and nothing arrives late. Only used on the main thread. The pictures are not kept alive here: Home holds
 * them while its tiles are there, and the app's screen takes over the one it needs.
 */
@Singleton
class TileFaces @Inject constructor() {
    private val pictures = HashMap<String, WeakReference<TilePicture>>()
    private val readFor = HashMap<String, Any>()
    private val names = HashMap<String, String>()

    /**
     * @param picture null for a tile that says in words what is saved.
     * @param key everything the picture was read for. While none of it has changed, reading again gives the same one.
     */
    internal fun show(appId: String, name: String, picture: TilePicture?, key: Any? = null) {
        names[appId] = name
        if (picture == null) pictures.remove(appId) else pictures[appId] = WeakReference(picture)
        if (picture == null || key == null) readFor.remove(appId) else readFor[appId] = key
    }

    /**
     * The picture that the tile showed last, if it is still here and nothing that it was read for has changed. A tile
     * that comes back, from another place or with animations turned off, then has it in its first frame.
     */
    internal fun unchanged(appId: String, key: Any): TilePicture? =
        pictures[appId]?.get()?.takeIf { readFor[appId] == key }

    /** The picture on the app's tile, if the app's page will look just like it. Only that one can grow into the page. */
    internal fun exact(appId: String): ImageBitmap? = pictures[appId]?.get()?.takeIf { it.exact }?.image
    internal fun name(appId: String): String? = names[appId]

    private var left: Triple<String, TilePicture, Long>? = null

    /** What an app's page showed when its screen was left just now. */
    internal fun leave(appId: String, picture: ImageBitmap) {
        left = Triple(appId, TilePicture(picture, exact = true), SystemClock.uptimeMillis())
    }

    /**
     * The picture for a tile to start on when its app was left a moment ago. The person has just seen it, so the tile
     * is whole in its first frame, also with animations turned off. Whether it stays is decided by the kept one, which
     * is read next. Given out once, and never an older one.
     */
    internal fun justLeft(appId: String): TilePicture? {
        val (id, picture, at) = left ?: return null
        left = null
        return picture.takeIf { id == appId && SystemClock.uptimeMillis() - at < JUST_LEFT_MILLIS }
    }

    internal fun keepOnly(appIds: Set<String>) {
        pictures.keys.retainAll(appIds)
        readFor.keys.retainAll(appIds)
        names.keys.retainAll(appIds)
    }
}

private const val JUST_LEFT_MILLIS = 1000L
