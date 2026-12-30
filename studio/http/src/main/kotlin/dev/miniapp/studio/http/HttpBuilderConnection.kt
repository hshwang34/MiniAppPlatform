package dev.miniapp.studio.http

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.Accepted
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.BuilderStatus
import dev.miniapp.studio.connection.ContractJson
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.Photo
import dev.miniapp.studio.connection.ProjectInfo
import dev.miniapp.studio.connection.RefusedCode
import dev.miniapp.studio.connection.isFileId
import java.io.IOException
import kotlin.io.encoding.Base64
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okio.buffer

/**
 * Talks to the builder service with JSON over HTTPS, and reads events as server-sent events.
 *
 * @param paired read again for every request, because pairing can change while Studio is open.
 */
internal class HttpBuilderConnection(
    private val base: HttpUrl,
    private val clients: PinnedClients,
    private val paired: suspend () -> KnownBuilder?,
) : BuilderConnection {
    override val isOnPhone = false

    override suspend fun status(): BuilderStatus {
        val status = read(url("status"), Status.serializer())
        if (status.service != "miniapp-builder" || status.apiVersion != 1) {
            throw BuilderProblem.NotTheBuilder("Something else answered, or a version that this app doesn't know")
        }
        return BuilderStatus(status.agent, designs = status.flow == "design")
    }

    override suspend fun projects() = read(url("projects"), Projects.serializer()).projects

    override suspend fun project(projectId: String) = read(url("projects", projectId), ProjectInfo.serializer())

    override suspend fun start(requestId: String, text: String, photos: List<Photo>) =
        post(Message(requestId, text, photos.map(::PhotoBody)), "projects")

    override suspend fun say(projectId: String, requestId: String, text: String, photos: List<Photo>, about: About?) =
        post(Message(requestId, text, photos.map(::PhotoBody), about), "projects", projectId, "messages")

    override suspend fun ready(projectId: String, requestId: String, version: String?) =
        post(ReadyBody(requestId, version), "projects", projectId, "ready")

    override suspend fun choose(projectId: String, requestId: String, eventId: Int, choice: String) =
        post(ChoiceBody(requestId, eventId, choice), "projects", projectId, "choices")

    override suspend fun cancel(projectId: String, requestId: String) =
        post(CancelBody(requestId), "projects", projectId, "cancel")

    override fun events(projectId: String, after: Int, onOpen: () -> Unit): Flow<BuilderEvent> = callbackFlow {
        val url = url("projects", projectId, "events").newBuilder().addQueryParameter("after", "$after").build()
        val builder = builder()
        val source =
            clients.of(builder).streams.newEventSource(
                Request.Builder().url(url).signed(builder),
                object : EventSourceListener() {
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
                        close(if (response != null && !response.isSuccessful) problem(response) else problem(t))
                    }
                },
            )
        awaitClose { source.cancel() }
    }.buffer(Channel.BUFFERED)

    override suspend fun file(fileId: String, maxBytes: Long): ByteArray {
        require(isFileId(fileId))
        return call(url("files", fileId)) { it.bytes(maxBytes) }
    }

    private fun url(vararg path: String) =
        base.newBuilder().addPathSegment("v1").apply { path.forEach(::addPathSegment) }.build()

    private suspend fun builder() = paired() ?: throw BuilderProblem.NotPaired()

    /** The token goes only into a request for the client that accepts nobody but this builder. */
    private fun Request.Builder.signed(builder: KnownBuilder) =
        header("Authorization", "Bearer ${builder.token.secret}").build()

    private suspend inline fun <reified T> post(body: T, vararg path: String): Accepted {
        val json = ContractJson.encodeToString(body).toRequestBody("application/json".toMediaType())
        return read(url(*path), Accepted.serializer(), json)
    }

    private suspend fun <T> read(url: HttpUrl, type: DeserializationStrategy<T>, body: RequestBody? = null): T =
        call(url, body) {
            try {
                ContractJson.decodeFromString(type, it.bytes(MAX_JSON_BYTES).decodeToString())
            } catch (e: SerializationException) {
                throw BuilderProblem.NotTheBuilder("The answer was not readable", e)
            }
        }

    private suspend fun <T> call(url: HttpUrl, body: RequestBody? = null, read: (Response) -> T): T {
        val builder = builder()
        val request = Request.Builder().url(url).apply { if (body != null) post(body) }.signed(builder)
        return clients.of(builder).client.newCall(request).answer {
            if (it.isSuccessful) read(it) else throw problem(it)
        }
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

    @Serializable
    private class Status(val service: String, val apiVersion: Int, val agent: String, val flow: String? = null)

    @Serializable
    private class Projects(val projects: List<ProjectInfo>)

    @Serializable
    private class Message(
        val requestId: String,
        val text: String,
        val photos: List<PhotoBody> = emptyList(),
        // Left out when there is none, because an older builder refuses what it doesn't know.
        val about: About? = null,
    )

    @Serializable
    private class ReadyBody(val requestId: String, val version: String? = null)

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
        const val MAX_JSON_BYTES = 2L * 1024 * 1024
        const val MAX_ERROR_BYTES = 16L * 1024
    }
}
