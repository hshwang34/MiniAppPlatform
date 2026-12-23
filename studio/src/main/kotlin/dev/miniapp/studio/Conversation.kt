package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.Answered
import dev.miniapp.studio.connection.BuilderEvent.OpensChoice
import dev.miniapp.studio.connection.BuilderEvent.Speaker
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.Step

internal sealed interface ChatItem {
    val id: String

    data class FromPerson(
        override val id: String,
        val text: String,
        val photos: List<Picture> = emptyList(),
        /** Photos still on the phone, by name. */
        val ownPhotos: List<String> = emptyList(),
        val sending: Boolean = false,
    ) : ChatItem

    data class FromBuilder(
        val event: BuilderEvent,
        /** The only choice that can still be made. */
        val open: Boolean = false,
        /** The ID of what the person chose. */
        val chosen: String? = null,
        /** True for the newest version that can be installed. */
        val newest: Boolean = false,
        /** True for a preview that opened again because the approved one could not be signed. */
        val signingFailed: Boolean = false,
    ) : ChatItem {
        override val id = "event-${event.id}"
    }
}

/** What the chat shows, worked out from the project alone. */
internal class Conversation(project: Project) {
    val open: OpensChoice?
    val items: List<ChatItem>

    /** One line about what is happening now, or null when it is the person's turn. */
    val working: String?

    /** True while the builder works and can be stopped. Signing can't be. */
    val canStop: Boolean
    val canWrite: Boolean

    /** All photos of the conversation, with those that are not sent yet. */
    val photos = project.draft.photos.size +
        project.events.sumOf { (it as? BuilderEvent.Said)?.photos?.size ?: 0 } +
        project.outbox.sumOf { (it.action as? Action.Say)?.photos?.size ?: 0 }

    init {
        val answers = project.events.filterIsInstance<Answered>().associateBy { it.eventId }
        val waiting = project.outbox.map { it.action }
        val chosenNow = waiting.filterIsInstance<Action.Choose>().associate { it.eventId to it.choice }
        // Only the newest choice can be open, whatever the builder says about older ones.
        val latest = project.events.filterIsInstance<OpensChoice>().lastOrNull()
        open = latest?.takeIf { it.id !in answers && waiting.isEmpty() && !project.gone }
        val newest = project.events.filterIsInstance<BuilderEvent.Ready>().lastOrNull()

        val previews = project.events.filterIsInstance<BuilderEvent.Preview>()

        val told = project.events.mapNotNull { event ->
            when (event) {
                is BuilderEvent.Progress, is Answered, is BuilderEvent.Unknown -> null
                is BuilderEvent.Said -> if (event.from == Speaker.PERSON) {
                    ChatItem.FromPerson("event-${event.id}", event.text, event.photos)
                } else ChatItem.FromBuilder(event)
                else -> ChatItem.FromBuilder(
                    event,
                    open = event == open,
                    chosen = answers[event.id]?.choice ?: chosenNow[event.id],
                    newest = event == newest,
                    signingFailed = event is BuilderEvent.Preview && previews.lastOrNull { it.id < event.id }?.let {
                        it.version == event.version && answers[it.id]?.choice == BuilderEvent.Preview.APPROVE
                    } == true,
                )
            }
        }
        val sending = project.outbox.mapNotNull { item ->
            (item.action as? Action.Say)?.let {
                ChatItem.FromPerson(item.requestId, it.text, ownPhotos = it.photos, sending = true)
            }
        }
        items = told + sending

        val last = project.events.lastOrNull()
        val busy = !project.gone && last != null && last.step in busySteps && latest?.takeIf { it.id !in answers } == null
        working = when {
            project.gone -> null
            Action.Cancel in waiting -> "Stopping"
            waiting.isNotEmpty() -> "Sending"
            busy -> (last as? BuilderEvent.Progress)?.let { plainLine(it.text, 300) } ?: "Working"
            else -> null
        }
        canStop = busy && waiting.isEmpty() && last.step != Step.APPROVED
        canWrite = !project.gone && working == null
    }

    private companion object {
        val busySteps = setOf(Step.DESCRIBED, Step.BUILDING, Step.APPROVED)
    }
}

/**
 * The installed app's checked name, or else the person's own first words. The builder's name for a draft is not
 * used, because this stands where the platform speaks.
 */
internal val Project.title: String
    get() = installed?.name ?: plainLine(firstWords.ifEmpty { draft.text }, 40).ifEmpty { "New app" }

/** One line for the Library: what this project is waiting for. */
internal val Project.status: String
    get() {
        val now = Conversation(this)
        val last = events.lastOrNull { it is BuilderEvent.Ready || it is BuilderEvent.Stopped }
        return when {
            gone -> "No longer on your computer"
            serverId == null && outbox.isEmpty() -> "Not sent yet"
            now.open is BuilderEvent.Layouts -> "Pick a layout"
            now.open is BuilderEvent.Preview -> "Ready for you to check"
            now.open != null -> "Has a question for you"
            now.working != null -> "In progress"
            last is BuilderEvent.Ready && installed?.version != last.version -> "Ready to install"
            last is BuilderEvent.Stopped -> "Stopped"
            installed != null -> "Installed. Open to change it"
            else -> "In progress"
        }
    }
