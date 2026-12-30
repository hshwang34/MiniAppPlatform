package dev.miniapp.studio

import android.graphics.ImageDecoder
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.PictureLimits
import dev.miniapp.studio.connection.fits
import dev.miniapp.studio.connection.isFileId
import dev.miniapp.studio.connection.isUsable
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pictures of one project. They are only ever turned into pixels, and never opened as anything else. */
internal class Pictures(
    private val store: ProjectStore,
    private val connection: BuilderConnection,
    private val key: String,
) {
    /** The same few pictures come back all the time while someone goes through the versions. */
    private val kept = object : LruCache<String, ImageBitmap>(MAX_KEPT_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /**
     * What the builder drew: ideas, drafts and previews. Null when it can't be fetched, or isn't a picture of the size
     * that was announced. That is checked before it is kept or decoded.
     *
     * @param longest how long a side is needed at most.
     */
    suspend fun drawn(picture: Picture, longest: Int = MAX_SHOWN): ImageBitmap? {
        if (!picture.isUsable) return null
        val name = "$picture $longest"
        kept[name]?.let { return it }
        return try {
            val bytes = store.file(key, picture.fileId) {
                connection.file(picture.fileId, PictureLimits.BYTES).also {
                    if (!picture.fits(it)) throw BuilderProblem.Unreachable("Not the picture that was announced")
                }
            }
            // One that was kept for another event was announced with that event's size.
            if (!picture.fits(bytes)) return null
            withContext(Dispatchers.IO) {
                decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), longest, onlyPng = true)
            }
                .also { kept.put(name, it) }
        } catch (_: IOException) {
            null
        }
    }

    /**
     * The same picture if it was shown a moment ago, without waiting. What is drawn with it is whole in its first frame.
     */
    fun kept(picture: Picture, longest: Int = MAX_SHOWN): ImageBitmap? = kept["$picture $longest"]

    /** A photo that the person sent, as the builder hands it back. */
    suspend fun sent(picture: Picture): ImageBitmap? {
        if (!isFileId(picture.fileId)) return null
        return try {
            val bytes = store.file(key, picture.fileId) { connection.file(picture.fileId, PictureLimits.BYTES) }
            withContext(Dispatchers.IO) { decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) }
        } catch (_: IOException) {
            null
        }
    }

    /** A photo that is still only on this phone. */
    suspend fun own(name: String): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            decode(ImageDecoder.createSource(store.photo(key, name)))
        } catch (_: IOException) {
            null
        }
    }

    /** Never larger than a screen needs, whatever size the picture claims to have. */
    private fun decode(source: ImageDecoder.Source, longest: Int = MAX_SHOWN, onlyPng: Boolean = false): ImageBitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            if (onlyPng && info.mimeType != "image/png") throw IOException("Not a PNG")
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = maxOf(info.size.width, info.size.height)
            if (side > longest) decoder.setTargetSampleSize((side + longest - 1) / longest)
        }.asImageBitmap()

    companion object {
        /** For a picture in a row of small ones. */
        const val SMALL = 480
        private const val MAX_SHOWN = 1_830
        private const val MAX_KEPT_BYTES = 32 * 1024 * 1024
    }
}
