package dev.miniapp.platform.web

import dev.miniapp.core.Pressed
import dev.miniapp.core.WidgetFacts
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.logQuietly
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What came of one try to draw a widget. */
sealed interface Drawing {
    /**
     * @param write writes the picture.
     * @param key what it is a picture of, if not of what was asked for: a press saves something first.
     */
    class Drawn(val facts: WidgetFacts, val key: WidgetKey? = null, val write: (OutputStream) -> Unit) : Drawing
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
 * A button that the person pressed on a widget. The app's code for it runs in the widget's page, which then draws what
 * is saved after it.
 */
class WidgetPress(val name: String) {
    /** What came of it. Known before the new picture is there. */
    val outcome = CompletableDeferred<Pressed>()
}

/**
 * Which widget is drawn next. One at a time, and only while no other page exists.
 *
 * For each tile at most one drawing waits, the newest. What the person just changed goes first. A widget that fails
 * is tried once more, after the others, and then left alone until its app's data or version changes: it costs the
 * others [limitMillis] twice and never more.
 *
 * A press goes before everything. It is tried once and never again by itself: nobody expects a button they pressed to do
 * something later. If it can't start within [pressMillis], or its page is needed for an app, nothing is saved.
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
    private val draw: suspend (WidgetKey, WidgetPress?) -> Drawing,
    private val keep: suspend (WidgetKey, Drawing.Drawn) -> Unit,
    private val rest: () -> Unit = {},
    private val limitMillis: Long = LIMIT_MILLIS,
    private val pressMillis: Long = PRESS_MILLIS,
) {
    private data class Tile(val appId: String, val wide: Boolean, val where: String)
    private val WidgetKey.tile get() = Tile(appId, wide, where)

    private val waiting = ArrayDeque<WidgetKey>()
    private val presses = ArrayDeque<Pair<WidgetKey, WidgetPress>>()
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

    /** Runs the app's code for a button on the widget of [key], and draws it anew. */
    fun press(key: WidgetKey, name: String): WidgetPress {
        val press = WidgetPress(name)
        val entry = key to press
        presses.addLast(entry)
        scope.launch {
            // Only until it starts. From then on the drawing has its own limit.
            delay(pressMillis)
            if (presses.remove(entry)) press.outcome.complete(Pressed.FAILED)
        }.also { timer -> press.outcome.invokeOnCompletion { timer.cancel() } }
        if (runner?.isActive != true) runner = scope.launch { run() }
        return press
    }

    /** Nothing is drawn any more for an app that isn't here. */
    fun keepOnly(appIds: Set<String>) {
        waiting.removeAll { it.appId !in appIds }
        presses.filter { it.first.appId !in appIds }.forEach {
            presses.remove(it)
            it.second.outcome.complete(Pressed.FAILED)
        }
        failedOnce.keys.retainAll { it.appId in appIds }
        _stopped.value = _stopped.value.filterKeys { it.appId in appIds }
    }

    private suspend fun run() {
        try {
            while (waiting.isNotEmpty() || presses.isNotEmpty()) {
                if (!free.value) {
                    rest()
                    free.first { it }
                }
                val pressed = presses.removeFirstOrNull()
                val press = pressed?.second
                val key = pressed?.first ?: waiting.removeFirstOrNull() ?: continue
                // A press draws something newer than what is asked for meanwhile, so that waits its turn.
                drawing = key.takeIf { press == null }
                val result = try {
                    withTimeoutOrNull(if (press == null) limitMillis else 2 * limitMillis) { draw(key, press) }
                        ?: Drawing.Failed
                } catch (_: CancellationException) {
                    // Only if this queue itself was ended. One from inside the drawing is a failure like any other.
                    currentCoroutineContext().ensureActive()
                    Drawing.Failed
                } catch (e: Exception) {
                    logQuietly("WidgetQueue", e)
                    Drawing.Failed
                } finally {
                    drawing = null
                    press?.outcome?.complete(Pressed.FAILED)
                }
                // Whatever else came of a press: its tile asks for a picture like any other that is no longer right.
                if (press != null && result !is Drawing.Drawn) continue
                when (result) {
                    is Drawing.Drawn -> {
                        failedOnce.remove(key.tile)
                        try {
                            keep(result.key ?: key, result)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logQuietly("WidgetQueue", e)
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
        const val PRESS_MILLIS = 5_000L
    }
}
