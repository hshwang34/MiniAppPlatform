package dev.miniapp.platform.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.collection.LruCache
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.miniapp.platform.playground.IDEAS
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.Cover
import dev.miniapp.screens.DesignArt
import java.io.IOException
import java.io.InputStream
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whether a picture is there. Until it is known, nothing else takes its place for a moment. */
internal sealed interface Shown {
    data object Loading : Shown
    data object None : Shown
    class Bitmap(val image: ImageBitmap) : Shown
}

/** The pictures that come with the Playground's apps. */
@Singleton
class GalleryPictures @Inject constructor(private val readyApps: ReadyApps) {
    private val known = LruCache<Triple<String, Boolean, Boolean>, ImageBitmap>(24)

    /**
     * One that is already read, so that a card doesn't start empty when it comes back.
     *
     * @param cover true for a card, which shows the app's widget if there is a picture of it.
     */
    internal fun now(packageId: String, dark: Boolean, cover: Boolean): ImageBitmap? = known[Triple(packageId, dark, cover)]

    internal suspend fun read(packageId: String, dark: Boolean, cover: Boolean): ImageBitmap? = now(packageId, dark, cover)
        ?: decode { readyApps.find(packageId)?.run { if (cover) cover(dark) else picture(dark) } }?.also { known.put(Triple(packageId, dark, cover), it) }
}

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
    internal fun unchanged(appId: String, key: Any): TilePicture? = pictures[appId]?.get()?.takeIf { readFor[appId] == key }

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

/** Null if there is no picture, or if it can't be read. */
internal suspend fun decode(open: suspend () -> InputStream?): ImageBitmap? = withContext(Dispatchers.IO) {
    try {
        open()?.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
    } catch (_: IOException) {
        null
    }
}

/** @param key what the picture depends on besides light and dark. While a new one is read, the old one stays. */
@Composable
internal fun shownPicture(vararg key: Any?, now: (dark: Boolean) -> ImageBitmap? = { null }, read: suspend (dark: Boolean) -> ImageBitmap?): State<Shown> {
    val dark = isSystemInDarkTheme()
    return produceState(now(dark)?.let(Shown::Bitmap) ?: Shown.Loading, dark, *key) { value = read(dark)?.let(Shown::Bitmap) ?: Shown.None }
}

/**
 * An idea's drawing, or the picture of an app that is ready. Without a picture, the sentence takes its place.
 *
 * @param named for places that don't say the app's name below. They show its first screen, and the others its widget.
 */
@Composable
internal fun PlaygroundArt(id: String, name: String, words: String?, named: Boolean, pictures: GalleryPictures) {
    val idea = IDEAS.find { it.idea.id == id }
    if (idea != null) return DesignArt(idea.design)
    // A search puts other apps into the same places, and none may show the picture of the one before.
    key(id) {
        val shown by shownPicture(now = { pictures.now(id, it, cover = !named) }) { pictures.read(id, it, cover = !named) }
        when (val now = shown) {
            is Shown.Bitmap -> AppPicture(now.image)
            Shown.None -> Cover(name, words, named)
            Shown.Loading -> Unit
        }
    }
}
