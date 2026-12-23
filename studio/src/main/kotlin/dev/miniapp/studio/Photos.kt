package dev.miniapp.studio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.core.graphics.createBitmap
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val MAX_PHOTO_SIDE = 1_600
private const val MAX_PHOTO_BYTES = 1_500_000

/**
 * Makes a new, smaller picture from the pixels of a photo. Nothing else of the original is kept: no place, time,
 * camera or embedded preview.
 *
 * @throws IOException when it can't be read or isn't a picture.
 */
internal suspend fun readPhoto(resolver: ContentResolver, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
    val source = ImageDecoder.createSource(resolver, uri)
    val decoded = try {
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > MAX_PHOTO_SIDE) {
                val scale = MAX_PHOTO_SIDE.toDouble() / longest
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
    } catch (e: SecurityException) {
        // The picker's permission to read it has ended.
        throw IOException(e)
    }
    // JPEG has no transparency, which would turn black.
    val bitmap = if (!decoded.hasAlpha()) decoded else {
        createBitmap(decoded.width, decoded.height).also {
            Canvas(it).run {
                drawColor(Color.WHITE)
                drawBitmap(decoded, 0f, 0f, null)
            }
        }
    }
    // A second picture for bright screens, which would only make the file larger.
    if (Build.VERSION.SDK_INT >= 34) bitmap.gainmap = null
    var jpeg = ByteArray(0)
    for (quality in listOf(85, 70, 50)) {
        jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
        if (jpeg.size <= MAX_PHOTO_BYTES) break
    }
    withoutDetails(jpeg)
}

/**
 * The same picture with only the parts that are needed to draw it. Encoding again already loses the details of
 * the original, and this makes sure of it, whatever an encoder adds.
 *
 * @throws IOException when it isn't a complete JPEG.
 */
internal fun withoutDetails(jpeg: ByteArray): ByteArray {
    fun byte(at: Int) = jpeg.getOrNull(at)?.toInt()?.and(0xff) ?: throw IOException("The picture is not complete")
    if (byte(0) != 0xff || byte(1) != 0xd8) throw IOException("Not a JPEG")
    val out = ByteArrayOutputStream(jpeg.size)
    out.write(jpeg, 0, 2)
    var at = 2
    while (true) {
        if (byte(at) != 0xff) throw IOException("Not a JPEG")
        val marker = byte(at + 1)
        if (marker == 0xff) { // Padding before a marker.
            at++
            continue
        }
        if (marker == 0xd9) { // The end. Anything after it is not part of this picture.
            out.write(jpeg, at, 2)
            return out.toByteArray()
        }
        var end = at + 2 + (byte(at + 2) shl 8 or byte(at + 3))
        if (end < at + 4) throw IOException("Not a JPEG")
        byte(end - 1)
        if (marker == 0xda) {
            // The pixels follow, up to the next marker that is not part of them.
            while (byte(end) != 0xff || byte(end + 1).let { it == 0 || it in 0xd0..0xd7 }) end++
        }
        // Application parts and comments hold the details. 0 and 14 say how to read the colours.
        val details = marker in 0xe1..0xed || marker == 0xef || marker == 0xfe
        if (!details) out.write(jpeg, at, end - at)
        at = end
    }
}
