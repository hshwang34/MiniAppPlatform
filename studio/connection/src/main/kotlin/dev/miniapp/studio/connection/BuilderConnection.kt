package dev.miniapp.studio.connection

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * The way to the builder on the person's computer. Nothing here knows about Android or about which app holds
 * the connection, so it can also sit behind a bound service.
 *
 * Every function that asks for work takes a request ID. Sending the same request again with the same ID does
 * the work once and gives the same answer, so a caller that got no answer can always try again.
 *
 * All functions throw [BuilderProblem] and nothing else, apart from cancellation.
 */
interface BuilderConnection {
    /** True when there is no computer, so nothing that the person sends leaves the phone. */
    val isOnPhone: Boolean

    /** Checks the connection and the pairing, and says what does the work. */
    suspend fun status(): BuilderStatus

    suspend fun projects(): List<ProjectInfo>

    suspend fun project(projectId: String): ProjectInfo

    suspend fun start(requestId: String, text: String, photos: List<Photo> = emptyList()): Accepted

    /**
     * Asks for other layouts, or for a change to a draft or an app. Refused as [RefusedCode.BUSY] while something runs.
     *
     * @param about what the person was looking at. A message about an older draft puts that one in front, which is how
     * to go back. Only for a project that has a draft.
     */
    suspend fun say(
        projectId: String,
        requestId: String,
        text: String,
        photos: List<Photo> = emptyList(),
        about: About? = null,
    ): Accepted

    /**
     * Asks for the check before the build, which arrives as a [BuilderEvent.Proposal]. It builds nothing.
     *
     * @param version the draft that the person was looking at.
     */
    suspend fun ready(projectId: String, requestId: String, version: String? = null): Accepted

    suspend fun choose(projectId: String, requestId: String, eventId: Int, choice: String): Accepted

    suspend fun cancel(projectId: String, requestId: String): Accepted

    /**
     * Every event after number [after], and then new ones as they happen. It has no end of its own. When the
     * connection is lost it fails with [BuilderProblem.Unreachable], and collecting again continues.
     */
    fun events(projectId: String, after: Int, onOpen: () -> Unit = {}): Flow<BuilderEvent>

    /** A picture or package. A file never changes, so it can be kept. */
    suspend fun file(fileId: String, maxBytes: Long): ByteArray
}

/** @param designs true when a project starts with the conversation that shapes the app. Older builders start with a plan. */
@Serializable
data class BuilderStatus(val agent: String, val designs: Boolean = false) {
    /** True for a stand-in with prepared answers. No AI is used, and no app is really made from the text. */
    val isScripted get() = agent == SCRIPTED

    companion object {
        const val SCRIPTED = "scripted"
    }
}

/** A photo as it leaves the phone: small, and without hidden details. */
class Photo(val jpeg: ByteArray)

@Serializable
data class Accepted(
    val projectId: String,
    /** What the request caused is at or before this event. */ val lastEventId: Int,
)

@Serializable
data class ProjectInfo(
    val id: String,
    val name: String,
    val step: Step = Step.OTHER,
    val running: Boolean,
    val openEventId: Int? = null,
    val lastEventId: Int,
    val appId: String? = null,
    val version: Int? = null,
    /** The draft in front. */
    val draft: String? = null,
)

sealed class BuilderProblem(message: String, cause: Throwable? = null) : IOException(message, cause) {
    /** No answer, or one that makes no sense. Trying again later may work. */
    open class Unreachable(message: String, cause: Throwable? = null) : BuilderProblem(message, cause)

    /** Something answered, but not as the builder that this app knows. */
    class NotTheBuilder(message: String, cause: Throwable? = null) : Unreachable(message, cause)

    /** The computer doesn't accept this phone. Trying again won't help until it is paired. */
    class NotPaired : BuilderProblem("This phone and the builder are not paired")

    /** The builder understood and said no. Trying again won't help. */
    class Refused(val code: RefusedCode, message: String = code.name) : BuilderProblem(message)
}

enum class RefusedCode { BAD_REQUEST, NOT_FOUND, BUSY, CHOICE_CLOSED, REQUEST_REUSED, TOO_LARGE, TOO_MANY, OTHER }

/** File IDs end up in paths and addresses, so nothing else may pass for one. */
fun isFileId(text: String) = fileId.matches(text)

private val fileId = Regex("f_[0-9a-f]{32}")

/** Replaces [this] in one step. After a crash or a power loss it holds either the old bytes or the new ones. */
fun File.replaceWith(bytes: ByteArray) {
    val draft = File(parentFile, "$name.draft")
    draft.outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }
    Files.move(draft.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}
