package dev.miniapp.demo

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color as Hue
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import dev.miniapp.screens.Paint
import kotlin.math.abs

/** Opens a picture at a size that is enough for the talk. Null if it can't be read. */
fun load(files: ContentResolver, uri: Uri): Bitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(files, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val shrink = maxOf(1, minOf(info.size.width, info.size.height) / 480)
        decoder.setTargetSampleSize(shrink)
    }
}.getOrNull()

/** The colors that stand out in a photo, made strong enough to draw with. Null if it has hardly any color. */
fun paintFrom(photo: Bitmap): Paint? {
    val small = Bitmap.createScaledBitmap(photo.copy(Bitmap.Config.ARGB_8888, false), 48, 48, true)
    val pixels = IntArray(48 * 48).also { small.getPixels(it, 0, 48, 0, 0, 48, 48) }
    val weight = FloatArray(12)
    val hues = Array(12) { FloatArray(2) }
    val hsv = FloatArray(3)
    for (pixel in pixels) {
        Hue.colorToHSV(pixel, hsv)
        if (hsv[1] < 0.2f || hsv[2] < 0.15f) continue
        val bin = ((hsv[0] + 15) / 30).toInt() % 12
        val share = hsv[1] * hsv[2]
        // Measured from the middle of its bin, because red lies on both sides of zero.
        val off = (hsv[0] - bin * 30 + 540) % 360 - 180
        weight[bin] += share
        hues[bin][0] += off * share
    }
    fun hue(bin: Int) = (bin * 30 + hues[bin][0] / weight[bin] + 360) % 360
    val first = weight.indices.maxBy { weight[it] }
    if (weight[first] < 20) return null
    val next = weight.indices.filter { minOf(abs(it - first), 12 - abs(it - first)) >= 2 }.maxBy { weight[it] }
    val main = hue(first)
    // Without a second color, the one across the color wheel stands out best.
    val accent = if (weight[next] > weight[first] * 0.06f) hue(next) else (main + 170) % 360
    fun color(hue: Float, strong: Float, light: Float) = Color(Hue.HSVToColor(floatArrayOf(hue, strong, light)))
    // Greens look much brighter than other colors that are just as strong.
    val light = if ((if (accent > 360) accent - 360 else accent) in 70f..190f) 0.62f else 0.88f
    val strong = color(main, 0.62f, 0.52f)
    return Paint(
        "Photo",
        strong,
        lerp(strong, Color(0xFFB4B8B6), 0.65f),
        color(accent, 0.66f, light),
        color(main, 0.09f, 0.95f),
        color(main, 0.35f, 0.16f),
    )
}
