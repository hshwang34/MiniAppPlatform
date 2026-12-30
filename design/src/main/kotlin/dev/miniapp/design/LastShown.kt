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

/**
 * What [value] was when this was last put together, and [value] itself the first time. For something that has to begin
 * in the same frame as the change it follows from, where an effect would come a frame late.
 */
@Composable
fun <T : Any> previousValue(value: T): T {
    val last = remember { Last(value) }
    val previous = last.value ?: value
    SideEffect { last.value = value }
    return previous
}

/** Not state: a new value alone puts together anew what uses it. */
private class Last<T : Any>(var value: T? = null)
