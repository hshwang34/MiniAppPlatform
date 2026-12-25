package dev.miniapp.companion.connections

import dev.miniapp.connections.door.BlockRequest
import dev.miniapp.connections.door.ConnectionReply
import dev.miniapp.connections.door.ConnectionsDoor
import dev.miniapp.connections.door.WebRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json

/** Where one reply goes. It is used exactly once for a request of the platform, and never for anyone else. */
internal fun interface Reply {
    fun send(text: String)
}

/**
 * The door without Android: who may ask, what is too large or unreadable, and exactly one reply for each request.
 * The service hands every call here with the caller's user id. Nothing is kept after the reply, and nothing is
 * written anywhere.
 *
 * @param workers where the asking happens, so that Android's own threads never wait for the web.
 */
internal class BrokerDoor(
    private val callers: Callers,
    private val broker: Broker,
    private val workers: ExecutorService = newWorkers(),
) {
    /** Only what is under way, by the platform's request id, so that it can be cancelled. */
    private val underWay = ConcurrentHashMap<String, Asking>()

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

    /** The request still gets its one reply, which then says that it failed. */
    fun cancel(uid: Int, requestId: String?) {
        if (requestId == null || !callers.isPlatform(uid)) return
        underWay[requestId]?.cancel()
    }

    /** Ends what is under way. For when Android takes the service away. */
    fun close() {
        underWay.values.forEach(Asking::cancel)
        workers.shutdown()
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
        val asking = Asking()
        // An id that is still under way would make cancel hit the wrong one.
        if (underWay.size >= MAX_AT_ONCE || underWay.putIfAbsent(requestId, asking) != null) return reply.send(FAILED)
        val work = Runnable {
            val text = try {
                // Whatever goes wrong in there, the platform learns only that it failed.
                val result = try {
                    answer(request, asking)
                } catch (_: Exception) {
                    failed
                }
                strict.encodeToString(if (asking.isCancelled) failed else result)
            } finally {
                underWay.remove(requestId, asking)
            }
            // Refused, not cut: half an answer would be read as a whole one.
            reply.send(if (text.length > longestReply) FAILED else text)
        }
        try {
            workers.execute(work)
        } catch (_: RejectedExecutionException) {
            underWay.remove(requestId, asking)
            reply.send(FAILED)
        }
    }

    private companion object {
        /** The platform makes its ids itself. Nothing it makes is longer. */
        const val MAX_ID = 100

        /** Running and waiting together. The platform limits each app long before this. */
        const val MAX_AT_ONCE = 16
        const val THREADS = 4

        /** A field that this version doesn't know is a request that it doesn't understand. */
        val strict = Json { explicitNulls = false }
        val FAILED = strict.encodeToString(failed)

        /** Threads that go away when nothing is asked, so that an idle companion holds nothing. */
        fun newWorkers(): ExecutorService =
            ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
                allowCoreThreadTimeOut(true)
            }
    }
}
