package dev.miniapp.studio.http

import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.RefusedCode
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.sse.EventSources
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer

/** Keeps the client for the paired builder, and ends everything of the last one when that changes. */
internal class PinnedClients {
    private var current: PinnedClient? = null

    @Synchronized
    fun of(builder: KnownBuilder): PinnedClient {
        current?.takeIf { it.fingerprint == builder.fingerprint }?.let { return it }
        close()
        return PinnedClient(builder.fingerprint).also { current = it }
    }

    @Synchronized
    fun close() {
        current?.client?.run {
            dispatcher.cancelAll()
            // Closing can still send something, which the main thread may not.
            dispatcher.executorService.execute(connectionPool::evictAll)
        }
        current = null
    }
}

/** Refuses every other certificate during the handshake, before anything is sent. */
internal class PinnedClient(val fingerprint: String) {
    // The service ends a connection after a few idle seconds. A request that finds it dead goes out again on a new
    // one, with the same request ID, so the service does the work once.
    val client = secureClient(OnlyThisCertificate(fingerprint)).retryOnConnectionFailure(true).build()

    // The service sends a comment every 15 seconds, so a longer silence means that the connection is gone.
    val streams = EventSources.createFactory(
        client.newBuilder().readTimeout(40, TimeUnit.SECONDS).addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val limited = EventLimit(response.body.source()).buffer()
            response.newBuilder().body(limited.asResponseBody(response.body.contentType())).build()
        }.build(),
    )
}

/**
 * Fails only with a [BuilderProblem]. Everything happens away from the caller's thread, also closing an answer that
 * nobody waits for any more: that can still send something, and Android ends an app that does so on its main thread.
 */
internal suspend fun <T> Call.answer(read: (Response) -> T): T = withContext(Dispatchers.IO) {
    val response = suspendCancellableCoroutine { next ->
        next.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) =
                next.resume(response) { _, unused, _ -> unused.close() }

            override fun onFailure(call: Call, e: IOException) = next.resumeWithException(problem(e))
        })
    }
    response.use {
        try {
            runInterruptible(Dispatchers.IO) { read(it) }
        } catch (e: BuilderProblem) {
            throw e
        } catch (e: IOException) {
            throw problem(e)
        }
    }
}

/** Stops reading at the limit, whatever the answer says about its own size. */
internal fun Response.bytes(limit: Long): ByteArray {
    val source = body.source()
    if (source.request(limit + 1)) throw BuilderProblem.Refused(RefusedCode.TOO_LARGE)
    return source.readByteArray()
}

/** The event reader keeps an event in memory until its end, so one without an end must be stopped. */
private class EventLimit(source: Source) : ForwardingSource(source) {
    private var sinceBlankLine = 0L
    private var lastWasNewline = false

    override fun read(sink: Buffer, byteCount: Long): Long {
        val start = sink.size
        val count = super.read(sink, byteCount)
        for (i in start until start + count) {
            val newline = sink[i] == '\n'.code.toByte()
            if (newline && lastWasNewline) sinceBlankLine = 0 else sinceBlankLine++
            // A carriage return is part of the line break.
            if (sink[i] != '\r'.code.toByte()) lastWasNewline = newline
        }
        if (sinceBlankLine > MAX_EVENT_BYTES) throw IOException("An event is too large")
        return count
    }

    private companion object {
        const val MAX_EVENT_BYTES = 256L * 1024
    }
}
