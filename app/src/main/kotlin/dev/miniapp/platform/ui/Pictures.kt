package dev.miniapp.platform.ui

import android.graphics.BitmapFactory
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
    private val known = LruCache<Pair<String, Boolean>, ImageBitmap>(24)

    /** One that is already read, so that a card doesn't start empty when it comes back. */
    internal fun now(packageId: String, dark: Boolean): ImageBitmap? = known[packageId to dark]

    internal suspend fun read(packageId: String, dark: Boolean): ImageBitmap? = now(packageId, dark)
        ?: decode { readyApps.find(packageId)?.picture(dark) }?.also { known.put(packageId to dark, it) }
}

/**
 * What each tile on Home shows now. An app's screen opens on the same face from its first frame, so the tile seems to
 * open and nothing arrives late. Only used on the main thread. The pictures are not kept alive here: Home holds them
 * while its tiles are there, and the app's screen takes over the one it needs.
 */
@Singleton
class TileFaces @Inject constructor() {
    private val pictures = HashMap<Pair<String, Boolean>, WeakReference<ImageBitmap>>()
    private val saved = HashMap<String, Int>()
    private val names = HashMap<String, String>()

    /** @param picture null for a tile that shows only what is counted. */
    internal fun show(appId: String, name: String, savedItems: Int, dark: Boolean, picture: ImageBitmap?) {
        names[appId] = name
        saved[appId] = savedItems
        if (picture == null) pictures.remove(appId to dark) else pictures[appId to dark] = WeakReference(picture)
    }

    internal fun picture(appId: String, dark: Boolean): ImageBitmap? = pictures[appId to dark]?.get()
    internal fun savedItems(appId: String): Int? = saved[appId]
    internal fun name(appId: String): String? = names[appId]

    internal fun keepOnly(appIds: Set<String>) {
        pictures.keys.retainAll { it.first in appIds }
        saved.keys.retainAll(appIds)
        names.keys.retainAll(appIds)
    }
}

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
 * @param named for places that don't say the app's name below.
 */
@Composable
internal fun PlaygroundArt(id: String, name: String, words: String?, named: Boolean, pictures: GalleryPictures) {
    val idea = IDEAS.find { it.idea.id == id }
    if (idea != null) return DesignArt(idea.design)
    // A search puts other apps into the same places, and none may show the picture of the one before.
    key(id) {
        val shown by shownPicture(now = { pictures.now(id, it) }) { pictures.read(id, it) }
        when (val now = shown) {
            is Shown.Bitmap -> AppPicture(now.image)
            Shown.None -> Cover(name, words, named)
            Shown.Loading -> Unit
        }
    }
}
