package dev.miniapp.studio

import dev.miniapp.studio.connection.Accepted
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.Photo
import dev.miniapp.studio.connection.RefusedCode
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class Link { FINE, LOST, NOT_PAIRED }

/** Why the builder didn't take something. What the person wrote goes back to the message field. */
internal enum class Notice { BUSY, TOO_LATE, TOO_LARGE, TOO_MANY, NOT_TAKEN }

/**
 * Sends what the person did and receives what happens, for one project, until it is cancelled. All state is in
 * [store], so it can stop at any moment and go on later, also in another process.
 *
 * Two can send the same thing for a while, when the person leaves the screen and comes back. The builder does it
 * once, and only the first answer counts here.
 */
internal class ProjectSync(
    private val store: ProjectStore,
    private val connection: BuilderConnection,
    private val key: String,
) {
    private val _link = MutableStateFlow(Link.FINE)
    val link: StateFlow<Link> = _link.asStateFlow()
    private val _notice = MutableStateFlow<Notice?>(null)
    val notice: StateFlow<Notice?> = _notice.asStateFlow()

    private val _scripted = MutableStateFlow<Boolean?>(null)
    /** Whether the builder that answers now is a stand-in. Null until it has said so. */
    val scripted: StateFlow<Boolean?> = _scripted.asStateFlow()
    private val retries = MutableStateFlow(0)

    fun retryNow() = retries.update { it + 1 }

    fun dismissNotice() {
        _notice.value = null
    }

    suspend fun run() = coroutineScope {
        launch { send() }
        launch { receive() }
    }

    /**
     * For when the person has left the screen: sends what is still waiting, and goes on listening until the builder
     * has nothing more to say for now. So the list of apps shows a question, a preview or a stop when it comes, and
     * not "In progress" until the conversation is opened again.
     */
    suspend fun followRest() = coroutineScope {
        val following = launch { run() }
        store.project(key).first { project -> project.outbox.isEmpty() && Conversation(project).working == null }
        following.cancel()
    }

    private suspend fun send() = store.project(key)
        .map { project -> project.outbox.firstOrNull { it.shownBy == null } }
        .distinctUntilChanged()
        .collect { if (it != null) deliver(it) }

    private suspend fun deliver(item: Outgoing) {
        var wait = FIRST_WAIT
        var failedThere = 0
        while (true) {
            val seen = retries.value
            try {
                val accepted = sendOnce(item) ?: return forget(item)
                _link.value = Link.FINE
                store.update(key) { project ->
                    if (!project.isWaiting(item)) return@update project
                    val rest = project.outbox - item
                    val shown = accepted.lastEventId <= project.lastEventId
                    project.copy(
                        serverId = accepted.projectId,
                        outbox = if (shown) rest else listOf(item.copy(shownBy = accepted.lastEventId)) + rest,
                    )
                }
                return
            } catch (e: BuilderProblem.Refused) {
                _link.value = Link.FINE
                return refused(item, e.code)
            } catch (e: BuilderProblem) {
                lost(e)
                // The builder is there and still can't take this, such as with an error of its own. Waiting changes
                // nothing then, so the person gets it back instead of a message that is sent for ever.
                if (e !is BuilderProblem.NotPaired && answersNow() && ++failedThere >= GIVE_UP_AFTER) {
                    _link.value = Link.FINE
                    return refused(item, RefusedCode.OTHER)
                }
            }
            wait = pause(wait, seen)
        }
    }

    private suspend fun answersNow(): Boolean = try {
        connection.status()
        true
    } catch (_: BuilderProblem) {
        false
    }

    private fun Project.isWaiting(item: Outgoing) =
        outbox.any { it.requestId == item.requestId && it.shownBy == null }

    /** Null when there is nothing to send it to. */
    private suspend fun sendOnce(item: Outgoing): Accepted? {
        val serverId = store.read(key).serverId
        return when (val action = item.action) {
            is Action.Say -> {
                val photos = withContext(Dispatchers.IO) {
                    action.photos.mapNotNull { name ->
                        try {
                            Photo(store.photo(key, name).readBytes())
                        } catch (_: IOException) {
                            null
                        }
                    }
                }
                if (serverId == null) connection.start(item.requestId, action.text, photos)
                else connection.say(serverId, item.requestId, action.text, photos, action.about)
            }
            is Action.AskToBuild -> serverId?.let { connection.ready(it, item.requestId, action.version) }
            is Action.Choose -> serverId?.let { connection.choose(it, item.requestId, action.eventId, action.choice) }
            is Action.Cancel -> serverId?.let { connection.cancel(it, item.requestId) }
        }
    }

    private suspend fun forget(item: Outgoing) {
        store.update(key) { it.copy(outbox = it.outbox - item) }
    }

    private suspend fun refused(item: Outgoing, code: RefusedCode) {
        var first = false
        store.update(key) { project ->
            first = project.isWaiting(item)
            if (!first) return@update project
            val say = item.action as? Action.Say
            project.copy(
                outbox = project.outbox - item,
                gone = project.gone || code == RefusedCode.NOT_FOUND,
                returned = say?.let { Draft(it.text, it.photos) } ?: project.returned,
            )
        }
        if (first) _notice.value = when (code) {
            RefusedCode.NOT_FOUND -> null // The conversation itself says so.
            RefusedCode.BUSY -> if (item.action is Action.Say) Notice.BUSY else Notice.NOT_TAKEN
            RefusedCode.CHOICE_CLOSED -> Notice.TOO_LATE
            RefusedCode.TOO_LARGE -> Notice.TOO_LARGE
            RefusedCode.TOO_MANY -> Notice.TOO_MANY
            else -> Notice.NOT_TAKEN
        }
    }

    /** Asked again for every connection, because the service can be started differently. */
    private suspend fun askWhoAnswers(): Boolean = try {
        connection.status().isScripted.also { _scripted.value = it }
    } catch (e: BuilderProblem.Refused) {
        // Says nothing about the project.
        throw BuilderProblem.Unreachable("The builder didn't say what it is", e)
    }

    /** For a new project, so that the person knows who will answer before they send anything. */
    private suspend fun askEarly() {
        var wait = FIRST_WAIT
        while (true) {
            val seen = retries.value
            try {
                askWhoAnswers()
                _link.value = Link.FINE
                return
            } catch (e: BuilderProblem) {
                lost(e)
            }
            wait = pause(wait, seen)
        }
    }

    private suspend fun receive() = coroutineScope {
        val early = launch { askEarly() }
        val serverId = store.project(key).mapNotNull { it.serverId }.first()
        early.cancelAndJoin()
        receive(serverId)
    }

    private suspend fun receive(serverId: String) {
        var wait = FIRST_WAIT
        while (true) {
            val seen = retries.value
            try {
                // First, so that every event is kept with the kind of builder that wrote it.
                val standIn = askWhoAnswers()
                store.update(key) { it.copy(scripted = standIn) }
                val after = store.read(key).lastEventId
                connection.events(serverId, after) { _link.value = Link.FINE }.collect { event ->
                    val last = store.read(key).lastEventId
                    if (event.id > last + 1) throw BuilderProblem.Unreachable("Event ${last + 1} is missing")
                    if (event.id == last + 1) {
                        // Looked at again, because another screen can follow the same project for a moment.
                        store.update(key) { if (it.lastEventId == last) it.receive(event) else it }
                        wait = FIRST_WAIT
                    }
                }
                lost(BuilderProblem.Unreachable("The stream ended"))
            } catch (e: BuilderProblem.Refused) {
                if (e.code == RefusedCode.NOT_FOUND) {
                    store.update(key) { it.copy(gone = true) }
                    return
                }
                lost(e)
            } catch (e: BuilderProblem) {
                lost(e)
            }
            wait = pause(wait, seen)
        }
    }

    private fun lost(problem: BuilderProblem) {
        _link.value = if (problem is BuilderProblem.NotPaired) Link.NOT_PAIRED else Link.LOST
    }

    /** Waits, but not once the person has asked to try again. Returns how long to wait the next time. */
    private suspend fun pause(wait: Duration, seen: Int): Duration {
        withTimeoutOrNull(wait) { retries.first { it != seen } }
        return minOf(wait * 2, LONGEST_WAIT)
    }

    private companion object {
        val FIRST_WAIT = 1.seconds
        val LONGEST_WAIT = 30.seconds

        /** A reply can get lost a few times in a row. More than this, with a builder that answers, is not chance. */
        const val GIVE_UP_AFTER = 4
    }
}

/** The builder takes no more than this in one message. */
internal const val MAX_PHOTOS = 4
internal const val MAX_TEXT = 4_000
