package dev.miniapp.studio.http

import dev.miniapp.studio.connection.Accepted
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.BuilderStatus
import dev.miniapp.studio.connection.ContractJson
import dev.miniapp.studio.connection.Photo
import dev.miniapp.studio.connection.ProjectInfo
import dev.miniapp.studio.connection.RefusedCode
import dev.miniapp.studio.connection.isFileId
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer

/**
 * Talks to the builder service with JSON over HTTP, and reads events as server-sent events.
 *
 * Only this device's own address is allowed, so the pairing token and the person's words never cross a
 * network unprotected. `adb reverse`, or something like it, leads from there to the computer.
 *
 * This does not prove who answers. While nothing forwards the port, another app on the phone could listen on
 * it and be sent the token. Before Studio is used outside development, the contract needs a way for the
 * builder to prove itself first.
 *
 * @param token read again for every request, because pairing can change while Studio is open.
 */
class HttpBuilderConnection(address: String, private val token: () -> String) : BuilderConnection {
    private val base: HttpUrl = address.toHttpUrl().also {
        require(it.host in thisDevice) { "The builder must be reached through this device's own address" }
    }

    private val client = OkHttpClient.Builder()
        // A redirect could carry the request to another place.
        .followRedirects(false)
        .followSslRedirects(false)
        // Sending again is for the caller to decide, with the same request ID.
        .retryOnConnectionFailure(false)
        .proxy(java.net.Proxy.NO_PROXY)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // The service sends a comment every 15 seconds, so a longer silence means that the connection is gone.
    private val streams = EventSources.createFactory(
        client.newBuilder().readTimeout(40, TimeUnit.SECONDS).addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val limited = EventLimit(response.body.source()).buffer()
            response.newBuilder().body(limited.asResponseBody(response.body.contentType())).build()
        }.build(),
    )

    override val isOnPhone = false

    override suspend fun status(): BuilderStatus {
        val status = read(get("status"), Status.serializer())
        if (status.service != "miniapp-builder" || status.apiVersion != 1) {
            throw BuilderProblem.Unreachable("Something else answered, or a version that this app doesn't know")
        }
        return BuilderStatus(status.agent)
    }

    override suspend fun projects() = read(get("projects"), Projects.serializer()).projects

    override suspend fun project(projectId: String) = read(get("projects", projectId), ProjectInfo.serializer())

    override suspend fun start(requestId: String, text: String, photos: List<Photo>) =
        post(Message(requestId, text, photos.map(::PhotoBody)), "projects")

    override suspend fun say(projectId: String, requestId: String, text: String, photos: List<Photo>) =
        post(Message(requestId, text, photos.map(::PhotoBody)), "projects", projectId, "messages")

    override suspend fun choose(projectId: String, requestId: String, eventId: Int, choice: String) =
        post(ChoiceBody(requestId, eventId, choice), "projects", projectId, "choices")

    override suspend fun cancel(projectId: String, requestId: String) =
        post(CancelBody(requestId), "projects", projectId, "cancel")

    override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> = callbackFlow {
        val url = url("projects", projectId, "events").newBuilder().addQueryParameter("after", "$after").build()
        val source = streams.newEventSource(request(url).build(), object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) = onOpen()

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                val event = try {
                    ContractJson.decodeFromString<BuilderEvent>(data)
                } catch (e: IllegalArgumentException) {
                    close(BuilderProblem.Unreachable("An event was not readable", e))
                    return
                }
                trySendBlocking(event)
            }

            override fun onClosed(eventSource: EventSource) {
                close(BuilderProblem.Unreachable("The builder ended the stream"))
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                close(if (response != null && !response.isSuccessful) problem(response) else unreachable(t))
            }
        })
        awaitClose { source.cancel() }
    }.buffer(Channel.BUFFERED)

    override suspend fun file(fileId: String, maxBytes: Long): ByteArray {
        require(isFileId(fileId))
        return call(get("files", fileId)) { it.bytes(maxBytes) }
    }

    private fun url(vararg path: String) =
        base.newBuilder().addPathSegment("v1").apply { path.forEach(::addPathSegment) }.build()

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("Authorization", "Bearer ${token()}")

    private fun get(vararg path: String) = request(url(*path)).build()

    private suspend inline fun <reified T> post(body: T, vararg path: String): Accepted {
        val json = ContractJson.encodeToString(body).toRequestBody("application/json".toMediaType())
        return read(request(url(*path)).post(json).build(), Accepted.serializer())
    }

    private suspend fun <T> read(request: Request, type: DeserializationStrategy<T>): T = call(request) {
        try {
            ContractJson.decodeFromString(type, it.bytes(MAX_JSON_BYTES).decodeToString())
        } catch (e: SerializationException) {
            throw BuilderProblem.Unreachable("The answer was not readable", e)
        }
    }

    private suspend fun <T> call(request: Request, read: (Response) -> T): T = client.newCall(request).answer().use {
        if (!it.isSuccessful) throw problem(it)
        try {
            runInterruptible(Dispatchers.IO) { read(it) }
        } catch (e: BuilderProblem) {
            throw e
        } catch (e: IOException) {
            throw unreachable(e)
        }
    }

    private suspend fun Call.answer(): Response = suspendCancellableCoroutine { next ->
        next.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) =
                next.resume(response) { _, unused, _ -> unused.close() }

            override fun onFailure(call: Call, e: IOException) = next.resumeWithException(unreachable(e))
        })
    }

    /** Stops reading at the limit, whatever the answer says about its own size. */
    private fun Response.bytes(limit: Long): ByteArray {
        val source = body.source()
        if (source.request(limit + 1)) throw BuilderProblem.Refused(RefusedCode.TOO_LARGE)
        return source.readByteArray()
    }

    private fun problem(response: Response): BuilderProblem = when (val status = response.code) {
        401, 403 -> BuilderProblem.NotPaired()
        404 -> BuilderProblem.Refused(RefusedCode.NOT_FOUND)
        409 -> BuilderProblem.Refused(
            when (errorCode(response)) {
                "busy" -> RefusedCode.BUSY
                "choice_closed" -> RefusedCode.CHOICE_CLOSED
                "request_reused" -> RefusedCode.REQUEST_REUSED
                else -> RefusedCode.OTHER
            },
        )
        413 -> BuilderProblem.Refused(RefusedCode.TOO_LARGE)
        429 -> BuilderProblem.Refused(RefusedCode.TOO_MANY)
        in 400..499 -> BuilderProblem.Refused(RefusedCode.BAD_REQUEST)
        else -> BuilderProblem.Unreachable("The builder answered with status $status")
    }

    private fun errorCode(response: Response): String? = try {
        ContractJson.decodeFromString<ErrorBody>(response.peekBody(MAX_ERROR_BYTES).string()).error.code
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun unreachable(cause: Throwable?) = BuilderProblem.Unreachable("The builder didn't answer", cause)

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
    }

    @Serializable
    private class Status(val service: String, val apiVersion: Int, val agent: String)

    @Serializable
    private class Projects(val projects: List<ProjectInfo>)

    @Serializable
    private class Message(val requestId: String, val text: String, val photos: List<PhotoBody> = emptyList())

    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    private class PhotoBody(
        val data: String,
        @EncodeDefault(EncodeDefault.Mode.ALWAYS) val type: String = "image/jpeg",
    ) {
        constructor(photo: Photo) : this(Base64.encode(photo.jpeg))
    }

    @Serializable
    private class ChoiceBody(val requestId: String, val eventId: Int, val choice: String)

    @Serializable
    private class CancelBody(val requestId: String)

    @Serializable
    private class ErrorBody(val error: Detail) {
        @Serializable
        class Detail(val code: String)
    }

    private companion object {
        val thisDevice = setOf("127.0.0.1", "localhost", "::1")
        const val MAX_JSON_BYTES = 2L * 1024 * 1024
        const val MAX_EVENT_BYTES = 256L * 1024
        const val MAX_ERROR_BYTES = 16L * 1024
    }
}
