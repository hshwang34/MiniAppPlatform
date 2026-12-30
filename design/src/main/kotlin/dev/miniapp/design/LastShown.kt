package dev.miniapp.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * [value], or once it is null the last one there was. For something that fades out or slides away: until it is gone it
 * goes on showing what it showed.
 */
@Composable
fun <T : Any> lastShown(value: T?): T? {
    val last = remember { Last<T>() }
    SideEffect { if (value != null) last.value = value }
    return value ?: last.value
}

/** Not state: it is only read once the value is gone, and that alone draws anew what uses it. */
private class Last<T : Any> {
    var value: T? = null
}
