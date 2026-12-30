package dev.miniapp.platform.ui.playground

import androidx.collection.LruCache
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import dev.miniapp.platform.playground.IDEAS
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.ui.decode
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.Cover
import dev.miniapp.screens.DesignArt
import javax.inject.Inject
import javax.inject.Singleton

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
    internal fun now(packageId: String, dark: Boolean, cover: Boolean): ImageBitmap? =
        known[Triple(packageId, dark, cover)]

    internal suspend fun read(packageId: String, dark: Boolean, cover: Boolean): ImageBitmap? =
        now(packageId, dark, cover)
            ?: decode {
                readyApps.find(packageId)?.run {
                    if (cover) cover(dark) else picture(dark)
                }
            }?.also { known.put(Triple(packageId, dark, cover), it) }
}

/** @param key what the picture depends on besides light and dark. While a new one is read, the old one stays. */
@Composable
internal fun shownPicture(
    vararg key: Any?,
    now: (dark: Boolean) -> ImageBitmap? = { null },
    read: suspend (dark: Boolean) -> ImageBitmap?,
): State<Shown> {
    val dark = isSystemInDarkTheme()
    return produceState(now(dark)?.let(Shown::Bitmap) ?: Shown.Loading, dark, *key) {
        value = read(dark)?.let(Shown::Bitmap) ?: Shown.None
    }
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
        val shown by shownPicture(now = { pictures.now(id, it, cover = !named) }) {
            pictures.read(id, it, cover = !named)
        }
        when (val now = shown) {
            is Shown.Bitmap -> AppPicture(now.image)
            Shown.None -> Cover(name, words, named)
            Shown.Loading -> Unit
        }
    }
}
