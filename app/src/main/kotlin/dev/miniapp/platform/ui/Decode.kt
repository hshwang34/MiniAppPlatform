package dev.miniapp.platform.ui

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Null if there is no picture, or if it can't be read. */
internal suspend fun decode(open: suspend () -> InputStream?): ImageBitmap? = withContext(Dispatchers.IO) {
    try {
        open()?.use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
    } catch (_: IOException) {
        null
    }
}
