package dev.miniapp.phonemodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Something large that is loaded on first use, used by one caller at a time, and closed when nobody has used it for
 * [idleMillis] or when the memory is needed.
 */
internal class Kept<T : AutoCloseable>(
    private val scope: CoroutineScope,
    private val idleMillis: Long,
    private val load: suspend () -> T,
) {
    private val turn = Mutex()
    private var value: T? = null
    private var idle: Job? = null

    @Volatile var isLoaded = false
        private set
    @Volatile var isLoading = false
        private set

    /** @param mayLoad false to fail with [IllegalStateException] instead of loading. */
    suspend fun <R> use(mayLoad: Boolean = true, block: suspend (T) -> R): R = turn.withLock {
        check(mayLoad || value != null) { "The model isn't loaded." }
        idle?.cancel()
        try {
            val ready = value ?: withContext(NonCancellable) { open() }
            // Loading can't be stopped. If the caller left in the meantime, the next one has it.
            currentCoroutineContext().ensureActive()
            block(ready)
        } finally {
            idle = scope.launch {
                delay(idleMillis)
                free()
            }
        }
    }

    /** Closes it now, or as soon as its user is done. */
    fun letGo() {
        if (isLoaded || isLoading) scope.launch { free() }
    }

    /** Like [letGo], and returns when it is closed. */
    suspend fun free() = turn.withLock { close() }

    private suspend fun open(): T {
        isLoading = true
        try {
            return load().also {
                value = it
                isLoaded = true
            }
        } finally {
            isLoading = false
        }
    }

    private fun close() {
        isLoaded = false
        value?.close()
        value = null
    }
}
