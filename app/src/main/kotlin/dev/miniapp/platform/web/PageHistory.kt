package dev.miniapp.platform.web

import dev.miniapp.core.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether Android's Back stays inside a mini-app. An app says that it opened an inner screen in the usual way of the
 * web, with `history.pushState`, and hears `popstate` when the person goes back.
 *
 * The page decides what it adds, so it could try to keep the person in it. What it adds right after a Back doesn't
 * count, and neither does more than a few steps. The arrow at the top never asks the page.
 */
internal class PageHistory(private val clock: Clock) {
    private var place = 0
    private var steps = 0
    private var wentBack: Long? = null

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()

    /** @param now where the page is in its own history. The first screen is 0. */
    fun visited(now: Int) {
        val added = now - place
        place = now
        val counts = wentBack?.let { clock.monotonicMillis() - it >= QUIET_MILLIS } ?: true
        set(if (added > 0 && counts) steps + added else minOf(steps, now))
    }

    /** The person went back. It counts at once, because a page that hangs never says that it moved. */
    fun back() {
        wentBack = clock.monotonicMillis()
        set(steps - 1)
    }

    private fun set(now: Int) {
        steps = now.coerceIn(0, MAX_STEPS)
        _canGoBack.value = steps > 0
    }

    companion object {
        const val MAX_STEPS = 8
        const val QUIET_MILLIS = 1_000L
    }
}
