package dev.miniapp.studio

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.Answered
import dev.miniapp.studio.connection.BuilderEvent.OpensChoice
import dev.miniapp.studio.connection.BuilderEvent.Speaker
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.Step
import dev.miniapp.studio.connection.safe

internal sealed interface ChatItem {
    val id: String

    data class FromPerson(
        override val id: String,
        val text: String,
        val photos: List<Picture> = emptyList(),
        /** Photos still on the phone, by name. */
        val ownPhotos: List<String> = emptyList(),
        val sending: Boolean = false,
        /** What the words were about, when that isn't just the newest draft. */
        val about: String? = null,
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

    /**
     * What the builder reported and has left behind in the work that is going on, oldest first. Only what it really
     * said. [working] is what it does now.
     */
    val finished: List<String>

    /** True while an app is being built, which takes minutes. */
    val isBuilding: Boolean

    /** When the person asked for the build that is going on, or null if this phone doesn't know. */
    val buildStarted: Long?

    /** True while the builder works and can be stopped. Signing can't be. */
    val canStop: Boolean
    val canWrite: Boolean

    /** Every version of the drawing, oldest first, without what can't be shown safely. The last one is in front. */
    val drafts = project.events.filterIsInstance<BuilderEvent.Draft>().map { it.safe() }

    /** True while the app is being shaped, and nothing is built. */
    val isDesigning = project.events.lastOrNull()?.step == Step.DESIGNING

    /** True while the drawing is what this is about: until there is a real app to look at, and again for its next version. */
    val showsDraft: Boolean

    /** The person can say that the drawing is what they want. The answer is a check, and not a build. */
    val canFinish: Boolean

    /** All photos that the person sent, with those that are not sent yet. */
    val photos = project.draft.photos.size +
        project.events.sumOf {
            (it as? BuilderEvent.Said)?.takeIf { said -> said.from == Speaker.PERSON }?.photos?.size ?: 0
        } +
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

        // Each one replaces the one before.
        val notes = project.events.filterIsInstance<BuilderEvent.Notes>().lastOrNull()

        val told = project.events.mapNotNull { event ->
            when (event) {
                is BuilderEvent.Progress, is Answered, is BuilderEvent.Unknown -> null
                is BuilderEvent.Notes -> if (event == notes) ChatItem.FromBuilder(event) else null
                is BuilderEvent.Draft -> ChatItem.FromBuilder(
                    drafts.first { it.id == event.id },
                    newest = event.id == drafts.last().id,
                )
                is BuilderEvent.Said -> if (event.from == Speaker.PERSON) {
                    ChatItem.FromPerson(
                        "event-${event.id}",
                        event.text,
                        event.photos,
                        about = event.about?.inWords(drafts.filter { it.id < event.id }),
                    )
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
                ChatItem.FromPerson(
                    item.requestId,
                    it.text,
                    ownPhotos = it.photos,
                    sending = true,
                    about = it.about?.inWords(drafts),
                )
            }
        }
        items = told + sending

        val last = project.events.lastOrNull()
        val busy = !project.gone && last != null && latest?.takeIf {
            it.id !in answers
        } == null && if (project.events.any { it.yourTurn }) !last.yourTurn
        else if (last.step == Step.DESIGNING) isDesignersTurn(project.events) else last.step in busySteps
        working = when {
            project.gone -> null
            Action.Cancel in waiting -> "Stopping"
            waiting.isNotEmpty() -> "Sending"
            busy -> (last as? BuilderEvent.Progress)?.let {
                plainLine(it.text, 300)
            } ?: if (last.step == Step.DESIGNING) "Thinking" else "Working"
            else -> null
        }
        isBuilding = working != null && last?.step == Step.BUILDING
        // The last one is not behind it yet. While something is being sent or stopped, nothing says that it is.
        finished = if (working == null) emptyList() else project.steps.dropLast(1).map { plainLine(it, 300) }
        buildStarted = project.buildStarted.takeIf { isBuilding }
        canStop = busy && waiting.isEmpty() && last.step != Step.APPROVED
        canWrite = !project.gone && working == null
        showsDraft = drafts.isNotEmpty() && last?.step in drawnSteps
        // Also after a stop. A drawing that is an app already has nothing left to finish.
        canFinish = canWrite && open == null && last?.step in finishSteps &&
            drafts.lastOrNull()?.takeIf { it.screens.isNotEmpty() && it.id > (newest?.id ?: 0) } != null
    }

    /**
     * Before the first event that says whose turn it is, and for an older builder that never does. This goes by what
     * came last, so between two events of one answer it can be wrong.
     */
    private fun isDesignersTurn(events: List<BuilderEvent>): Boolean =
        when (val last = events.lastOrNull { it !is BuilderEvent.Notes && it !is BuilderEvent.Unknown }) {
            is BuilderEvent.Progress -> true
            is BuilderEvent.Said -> last.from == Speaker.PERSON
            // "Not yet" asks for nothing, so there may be no answer to wait for.
            is Answered -> last.choice != BuilderEvent.Proposal.NOT_YET
            else -> false
        }

    private companion object {
        val busySteps = setOf(Step.DESCRIBED, Step.BUILDING, Step.APPROVED)
        val finishSteps = setOf(Step.DESIGNING, Step.STOPPED)
        val drawnSteps = setOf(Step.DESIGNING, Step.BUILDING, Step.STOPPED)
    }
}

/** @param drafts those that were there when it was said. */
private fun About.inWords(drafts: List<BuilderEvent.Draft>): String? {
    val at = drafts.indexOfFirst { it.version == version }
    if (at < 0) return null
    val older = if (at < drafts.lastIndex) "drawing ${at + 1}" else null
    val title = drafts[at].screens.find { it.id == screen }?.let { plainLine(it.title) }
    val place = if (part == null) null else if (title == null) "a part" else "a part of $title"
    return listOfNotNull(place, older).takeIf { it.isNotEmpty() }?.joinToString(" in ", "About ")
}

/**
 * The one name of a chat, in its top bar and in the list of chats: the installed app's checked name, or else the name
 * the app was given in its newest check before a build, preview or finished version, or else the person's own first
 * words. A name for a drawing alone is not used, because the designer may still change it with every answer.
 */
internal val Project.title: String
    get() = installed?.name ?: named ?: plainLine(firstWords.ifEmpty { draft.text }, MAX_TITLE).ifEmpty { "New app" }

private val Project.named: String?
    get() = events.asReversed().firstNotNullOfOrNull {
        when (it) {
            is BuilderEvent.Proposal -> it.name
            is BuilderEvent.Preview -> it.name
            is BuilderEvent.Ready -> it.name
            else -> null
        }
    }?.let { plainLine(it, MAX_TITLE) }?.takeIf(String::isNotBlank)

/** A title is one line, here and in the list. */
private const val MAX_TITLE = 40

/** One line for the Library: what this project is waiting for. */
internal val Project.status: String
    get() {
        val now = Conversation(this)
        val last = events.lastOrNull { it is BuilderEvent.Ready || it is BuilderEvent.Stopped }
        return when {
            gone -> "No longer on your computer"
            serverId == null && outbox.isEmpty() -> "Not sent yet"
            now.open is BuilderEvent.Layouts -> if (now.open.step == Step.DESIGNING) "Pick an idea" else "Pick a layout"
            now.open is BuilderEvent.Similar -> "Found an app like yours"
            now.open is BuilderEvent.Proposal -> "Ready to build when you are"
            now.open is BuilderEvent.Preview -> "Ready for you to check"
            now.open != null -> "Has a question for you"
            now.working != null -> "In progress"
            now.canFinish -> if (installed == null) "Drawing ${now.drafts.size}. Not built yet"
            else "Installed. Drawing ${now.drafts.size} isn't built yet"
            // The same words as the card in the chat, which offers nothing to install either.
            last is BuilderEvent.Ready && installed?.version != last.version ->
                if (alreadyThere(last) != null) ALREADY_THERE else "Ready to install"
            last is BuilderEvent.Stopped -> "Stopped"
            installed != null -> INSTALLED
            else -> "In progress"
        }
    }

private const val INSTALLED = "Installed"
private const val ALREADY_THERE = "Already on this phone"

/** The newest version is on the phone, or one that keeps it from being installed, and nothing waits for the person. */
internal val Project.isFinished get() = status.let { it == INSTALLED || it == ALREADY_THERE }

/**
 * True while there is something to go on with: it is still drawn or built, it waits for an answer or an install, or
 * words for it are written and not sent. Someone who asks for Make again finds such a chat as they left it. After
 * that, they find the start.
 */
internal val Project.isUnderWay get() = !gone && (!isFinished || !draft.isEmpty)
