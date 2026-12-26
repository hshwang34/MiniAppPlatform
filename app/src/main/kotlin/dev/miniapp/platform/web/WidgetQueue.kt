package dev.miniapp.platform.web

import dev.miniapp.platform.data.WidgetKey
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What came of one try to draw a widget. */
sealed interface Drawing {
    /** @param write writes the picture. */
    class Drawn(val label: String, val write: (OutputStream) -> Unit) : Drawing
    /** It crashed, said that it failed, or took too long. */
    data object Failed : Drawing
    /** An app or a tool needed the page. Nothing was wrong with the widget, so it is drawn later. */
    data object GaveWay : Drawing
    /** This phone can't draw widgets at all. Trying again would not help. */
    data object Refused : Drawing
    /** The app was removed or updated in the meantime. */
    data object Gone : Drawing
}

/**
 * Which widget is drawn next. One at a time, and only while no other page exists.
 *
 * For each tile at most one drawing waits, the newest. What the person just changed goes first. A widget that fails
 * is tried once more, after the others, and then left alone until its app's data or version changes: it costs the
 * others [limitMillis] twice and never more.
 *
 * Only used on one thread, the one of [scope].
 *
 * @param free false while another page exists. Drawing waits for it.
 * @param draw draws one. It is cancelled after [limitMillis] and must then leave nothing running.
 * @param keep takes the finished picture.
 * @param rest called when nothing is drawn for now, so that whatever drawing needs can be given up.
 */
class WidgetQueue(
    private val scope: CoroutineScope,
    private val free: StateFlow<Boolean>,
    private val draw: suspend (WidgetKey) -> Drawing,
    private val keep: suspend (WidgetKey, Drawing.Drawn) -> Unit,
    private val rest: () -> Unit = {},
    private val limitMillis: Long = LIMIT_MILLIS,
) {
    private data class Tile(val appId: String, val wide: Boolean, val where: String)
    private val WidgetKey.tile get() = Tile(appId, wide, where)

    private val waiting = ArrayDeque<WidgetKey>()
    private var drawing: WidgetKey? = null
    private var runner: Job? = null
    /** The tiles whose last try failed, with what they showed then. */
    private val failedOnce = HashMap<Tile, Any>()
    private val _stopped = MutableStateFlow<Map<Tile, Any>>(emptyMap())

    /** Changes whenever a widget is stopped or may be tried again. */
    val stopped: StateFlow<*> = _stopped.asStateFlow()

    /** True if this widget failed twice with the same data and version. Its tile says so until one of them changes. */
    fun isStopped(key: WidgetKey): Boolean = _stopped.value[key.tile] == key.state

    /**
     * Asks for a picture for exactly [key].
     *
     * @param first true for what the person just changed. It is drawn before everything that waits.
     */
    fun request(key: WidgetKey, first: Boolean = false) {
        val tile = key.tile
        // New data or a new version: what went wrong before says nothing about this one.
        if (failedOnce[tile]?.let { it != key.state } == true) failedOnce.remove(tile)
        _stopped.value[tile]?.let { if (it != key.state) _stopped.value -= tile else return }
        if (drawing == key) return
        val at = waiting.indexOfFirst { it.tile == tile }
        when {
            at < 0 -> if (first) waiting.addFirst(key) else waiting.addLast(key)
            first -> {
                waiting.removeAt(at)
                waiting.addFirst(key)
            }
            // The newest wins, in the place of the one before.
            else -> waiting[at] = key
        }
        if (runner?.isActive != true) runner = scope.launch { run() }
    }

    /** Nothing is drawn any more for an app that isn't here. */
    fun keepOnly(appIds: Set<String>) {
        waiting.removeAll { it.appId !in appIds }
        failedOnce.keys.retainAll { it.appId in appIds }
        _stopped.value = _stopped.value.filterKeys { it.appId in appIds }
    }

    private suspend fun run() {
        try {
            while (waiting.isNotEmpty()) {
                if (!free.value) {
                    rest()
                    free.first { it }
                }
                val key = waiting.removeFirstOrNull() ?: break
                drawing = key
                val result = try {
                    withTimeoutOrNull(limitMillis) { draw(key) } ?: Drawing.Failed
                } catch (_: CancellationException) {
                    // Only if this queue itself was ended. One from inside the drawing is a failure like any other.
                    currentCoroutineContext().ensureActive()
                    Drawing.Failed
                } catch (_: Exception) {
                    Drawing.Failed
                } finally {
                    drawing = null
                }
                when (result) {
                    is Drawing.Drawn -> {
                        failedOnce.remove(key.tile)
                        try {
                            keep(key, result)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // For example a full disk. The tile asks again when it is next shown.
                        }
                    }
                    // Back to the front, unless something newer came for the same tile.
                    Drawing.GaveWay -> if (waiting.none { it.tile == key.tile }) waiting.addFirst(key)
                    Drawing.Failed -> failed(key)
                    Drawing.Refused -> _stopped.value += key.tile to key.state
                    Drawing.Gone -> Unit
                }
            }
        } finally {
            rest()
        }
    }

    private fun failed(key: WidgetKey) {
        val tile = key.tile
        if (failedOnce[tile] == key.state) {
            failedOnce.remove(tile)
            _stopped.value += tile to key.state
            return
        }
        failedOnce[tile] = key.state
        // Once more, quietly, after the others. Something newer for the same tile is its second try.
        if (waiting.none { it.tile == tile }) waiting.addLast(key)
    }

    companion object {
        const val LIMIT_MILLIS = 4_000L
    }
}
