package dev.miniapp.companion.connections

import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.connections.door.WebRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json

/** Where one reply goes. It is used exactly once for a request of the platform, and never for anyone else. */
internal fun interface Reply {
    fun send(text: String)
}

/** Ends requests that take too long. */
internal interface Timer {
    /** Runs [action] after [millis], unless the function that this returns is called first. */
    fun after(millis: Long, action: () -> Unit): () -> Unit

    fun close()
}

/**
 * The door without Android: who may ask, what is too large or unreadable, and exactly one reply for each request.
 * The service hands every call here with the caller's user id. Nothing is kept after the reply, and nothing is
 * written anywhere.
 *
 * A request has [DEADLINE_MILLIS] from the moment it arrives, also while it waits for a free thread. Then it is
 * answered as failed and makes room, whatever its thread still does.
 *
 * Replies are handed over one after the other, with a pause after a long one. Android drops what doesn't fit into
 * the room that one app has for such messages, about half a megabyte, and tells nobody. The platform gets no receipt
 * either way, so it needs a time limit of its own.
 *
 * @param workers where the asking happens, so that Android's own threads never wait for the web.
 * @param now milliseconds that only go up.
 * @param pause waits that many milliseconds.
 */
internal class BrokerDoor(
    private val callers: Callers,
    private val broker: Broker,
    private val workers: ExecutorService = newWorkers(),
    private val timer: Timer = ThreadTimer(),
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
) {
    /** Only what is not answered yet, by the platform's request id, so that it can be cancelled. */
    private val underWay = ConcurrentHashMap<String, Pending>()
    private val handing = Any()
    private var lastLongReply: Long? = null

    /** @throws SecurityException for every caller but the platform. */
    fun version(uid: Int): Int {
        if (!callers.isPlatform(uid)) throw SecurityException("Only the platform may ask.")
        return ConnectionsDoor.VERSION
    }

    fun call(uid: Int, requestId: String?, request: String?, reply: Reply?) =
        ask(uid, requestId, request, reply, ConnectionsDoor.MAX_CALL) { text, asking ->
            broker.call(strict.decodeFromString<BlockRequest>(text), asking)
        }

    fun get(uid: Int, requestId: String?, request: String?, reply: Reply?) =
        ask(uid, requestId, request, reply, ConnectionsDoor.MAX_GET_ANSWER) { text, asking ->
            broker.get(strict.decodeFromString<WebRequest>(text), asking)
        }

    /** The request gets its one reply at once, which says that it failed. */
    fun cancel(uid: Int, requestId: String?) {
        if (requestId == null || !callers.isPlatform(uid)) return
        underWay[requestId]?.finish(FAILED, end = true)
    }

    /** Ends what is under way. For when Android takes the service away. */
    fun close() {
        underWay.values.toList().forEach { it.finish(FAILED, end = true) }
        workers.shutdown()
        timer.close()
    }

    private fun ask(
        uid: Int,
        requestId: String?,
        request: String?,
        reply: Reply?,
        longestReply: Int,
        answer: (String, Asking) -> ConnectionReply,
    ) {
        // A stranger gets no reply at all: nothing is sent to an app from someone else.
        if (reply == null || !callers.isPlatform(uid)) return
        if (requestId == null || requestId.length > MAX_ID || request == null || request.length > ConnectionsDoor.MAX_CALL) {
            return reply.send(FAILED)
        }
        val pending = Pending(requestId, reply)
        // An id that is still under way would make cancel hit the wrong one.
        if (underWay.size >= MAX_AT_ONCE || underWay.putIfAbsent(requestId, pending) != null) return reply.send(FAILED)
        try {
            pending.forget = timer.after(DEADLINE_MILLIS) { pending.finish(FAILED, end = true) }
            workers.execute {
                // It may have waited here until its time was up, or been cancelled.
                if (pending.isAnswered) return@execute
                val text = try {
                    val found = strict.encodeToString(answer(request, pending.asking))
                    // Refused, not cut: half an answer would be read as a whole one.
                    if (found.length > longestReply) FAILED else found
                } catch (_: Throwable) {
                    // Whatever goes wrong in there, also running out of memory over an answer, the platform learns
                    // only that it failed. A thread that died here would leave it waiting.
                    FAILED
                }
                pending.finish(text)
            }
        } catch (_: RejectedExecutionException) {
            pending.finish(FAILED, end = true)
        }
    }

    /** One after the other. A long one is followed by a pause, so that the platform has taken it before the next. */
    private fun hand(reply: Reply, text: String) {
        // Short ones of every request that may be under way fit together, beside a long one.
        if (text.length <= SHORT) return reply.send(text)
        synchronized(handing) {
            val wait = lastLongReply?.let { it + SPACING_MILLIS - now() } ?: 0
            if (wait > 0) {
                try {
                    pause(wait)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            reply.send(text)
            lastLongReply = now()
        }
    }

    /** A request that has no reply yet. */
    private inner class Pending(private val id: String, private val reply: Reply) {
        val asking = Asking()
        private val answered = AtomicBoolean()

        /** Takes the deadline back. */
        @Volatile var forget: () -> Unit = {}

        val isAnswered: Boolean get() = answered.get()

        /**
         * Sends [text] unless a reply was sent before, so that a deadline, a cancel and an answer that arrive
         * together still make one reply.
         *
         * @param end true when the asking should stop, because nobody waits for it now.
         */
        fun finish(text: String, end: Boolean = false) {
            if (!answered.compareAndSet(false, true)) return
            forget()
            underWay.remove(id, this)
            if (end) asking.cancel()
            hand(reply, text)
        }
    }

    internal companion object {
        /** For the whole request, from its arrival. The web client has the same limit for its part. */
        const val DEADLINE_MILLIS = 10_000L

        /** A reply up to this length is handed over without waiting. */
        const val SHORT = 4_000

        /** The pause after a longer reply. */
        const val SPACING_MILLIS = 250L

        /** The platform makes its ids itself. Nothing it makes is longer. */
        private const val MAX_ID = 100

        /** Running and waiting together. The platform limits each app long before this. */
        private const val MAX_AT_ONCE = 16
        private const val THREADS = 4

        /** A field that this version doesn't know is a request that it doesn't understand. */
        private val strict = Json { explicitNulls = false }
        private val FAILED = strict.encodeToString(failed)

        /** Threads that go away when nothing is asked, so that an idle companion holds nothing. */
        private fun newWorkers(): ExecutorService =
            ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
                allowCoreThreadTimeOut(true)
            }
    }
}

private class ThreadTimer : Timer {
    private val thread = ScheduledThreadPoolExecutor(1).apply {
        removeOnCancelPolicy = true
        setKeepAliveTime(30, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
    }

    /** @throws RejectedExecutionException after [close]. */
    override fun after(millis: Long, action: () -> Unit): () -> Unit {
        val set = thread.schedule(Runnable { action() }, millis, TimeUnit.MILLISECONDS)
        return { set.cancel(false) }
    }

    override fun close() {
        thread.shutdownNow()
    }
}
