package dev.miniapp.studio.connection

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule

/** Where a project stands, as the builder says with every event. */
@Serializable
enum class Step {
    /** The conversation that shapes the app. Nothing is built yet. */
    @SerialName("designing") DESIGNING,
    @SerialName("described") DESCRIBED,
    @SerialName("layouts") LAYOUTS,
    @SerialName("building") BUILDING,
    @SerialName("preview") PREVIEW,
    @SerialName("approved") APPROVED,
    @SerialName("ready") READY,
    @SerialName("stopped") STOPPED,
    /** From a newer builder. */
    @SerialName("other") OTHER,
}

@Serializable
data class Picture(val fileId: String, val width: Int, val height: Int, val description: String)

@Serializable
data class Choice(val id: String, val label: String)

/** What a message is about: a version of the draft, and maybe one of its screens and a part in it. */
@Serializable
data class About(val version: String, val screen: String? = null, val part: String? = null)

/**
 * Something that happened in a project, numbered from 1 without gaps. The format is
 * `builder/contract/studio-api/schema.json`.
 *
 * Every text in here was written by the builder or by an AI model. Show it as plain text only.
 */
@Serializable
sealed interface BuilderEvent {
    val id: Int
    val step: Step

    /** True on the last event of an answer: nothing is running, and the next move is the person's. */
    val yourTurn: Boolean

    /** An event that waits for the person to pick one of [choices]. An [Answered] event closes it. */
    sealed interface OpensChoice : BuilderEvent {
        val choices: List<Choice>
    }

    @Serializable
    @SerialName("said")
    data class Said(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val from: Speaker = Speaker.AGENT,
        val text: String,
        val photos: List<Picture> = emptyList(),
        val about: About? = null,
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    @Serializable
    enum class Speaker {
        @SerialName("person") PERSON,
        @SerialName("agent") AGENT,
    }

    /** A question from the designer. A message answers it too, in the person's own words. */
    @Serializable
    @SerialName("ask")
    data class Ask(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val question: String,
        override val choices: List<Choice>,
        override val yourTurn: Boolean = false,
    ) : OpensChoice

    /** Apps that exist already and do much the same. A message answers it too. The builder doesn't know which are on this phone. */
    @Serializable
    @SerialName("similar")
    data class Similar(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val apps: List<SimilarApp>,
        override val choices: List<Choice>,
        override val yourTurn: Boolean = false,
    ) : OpensChoice {
        companion object {
            const val FRESH = "fresh"
        }
    }

    /** @property appId only for asking the platform about it. */
    @Serializable
    data class SimilarApp(
        val appId: String,
        val name: String,
        val about: String,
        val same: String,
        val different: String,
    )

    /**
     * A drawing of the app, as pictures. It is not an app, and nothing in it runs. The newest one is in front, and an
     * older one never changes. Show only what [safe] leaves of it.
     */
    @Serializable
    @SerialName("draft")
    data class Draft(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val version: String,
        /** The version that it was changed from. */
        val from: String? = null,
        val name: String,
        val description: String,
        /** The first one is what opens. */
        val screens: List<DraftScreen>,
        /** Things to try next. Sending one as a message asks for it. */
        val ideas: List<String> = emptyList(),
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    @Serializable
    data class DraftScreen(
        val id: String,
        val title: String,
        val picture: Picture,
        val parts: List<DraftPart> = emptyList(),
    )

    /** A rectangle in the picture's own pixels, and the screen that a tap on it opens. */
    @Serializable
    data class DraftPart(
        val id: String,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val leadsTo: String? = null,
        /** For example what is written on a button. Null for a part without words, and from an older builder. */
        val name: String? = null,
    )

    /** What the designer knows about the app so far. Each one replaces the one before. */
    @Serializable
    @SerialName("notes")
    data class Notes(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val notes: List<Note>,
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    @Serializable
    data class Note(val title: String, val text: String, /** True when the person never said it. */ val guess: Boolean)

    /** The check before the build. Nothing is built until the person chooses [BUILD]. */
    @Serializable
    @SerialName("proposal")
    data class Proposal(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val version: String,
        val name: String,
        val summary: String,
        val statements: List<String> = emptyList(),
        val guesses: List<String> = emptyList(),
        /** Only for an app that exists already: what will be different in it. */
        val changes: List<String> = emptyList(),
        override val choices: List<Choice>,
        override val yourTurn: Boolean = false,
    ) : OpensChoice {
        companion object {
            const val BUILD = "build"
            const val NOT_YET = "not-yet"
        }
    }

    @Serializable
    @SerialName("plan")
    data class Plan(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val summary: String,
        val assumptions: List<String> = emptyList(),
        /** What will be true of the app. A person can check each one by using it. */
        val statements: List<String> = emptyList(),
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    /** At [Step.DESIGNING] these are ideas for the app, and picking one leads to a draft. Otherwise it leads to a build. */
    @Serializable
    @SerialName("layouts")
    data class Layouts(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val layouts: List<Layout>,
        override val choices: List<Choice>,
        override val yourTurn: Boolean = false,
    ) : OpensChoice

    @Serializable
    data class Layout(val choice: String, val name: String, val description: String, val picture: Picture)

    @Serializable
    @SerialName("progress")
    data class Progress(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val text: String,
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    /**
     * The app passed its checks. Nothing is signed until the person chooses [APPROVE].
     *
     * @property uses what the app uses besides what it keeps: listed services, what it reads of the person's own, and
     * web addresses in full. The builder writes these lines from the app's description, never the AI. Empty for an
     * app that uses none, and from a builder that doesn't say.
     */
    @Serializable
    @SerialName("preview")
    data class Preview(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val name: String,
        val version: Int,
        val pictures: List<Picture>,
        val stores: List<Stored>,
        val tools: List<Tool>,
        val resetsAccess: Boolean,
        override val choices: List<Choice>,
        override val yourTurn: Boolean = false,
        val uses: List<String> = emptyList(),
    ) : OpensChoice {
        companion object {
            const val APPROVE = "approve"
            const val DISCARD = "discard"
        }
    }

    @Serializable
    data class Stored(val title: String, val fields: List<String>)

    @Serializable
    data class Tool(val title: String, val description: String, val changes: Boolean)

    @Serializable
    @SerialName("question")
    data class Question(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val problem: String,
        val question: String,
        val stillWorks: String? = null,
        override val choices: List<Choice>,
        override val yourTurn: Boolean = false,
    ) : OpensChoice

    @Serializable
    @SerialName("answered")
    data class Answered(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val eventId: Int,
        /** Null when a message or a cancel closed it. */
        val choice: String? = null,
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    @Serializable
    @SerialName("ready")
    data class Ready(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val name: String,
        val appId: String,
        val version: Int,
        @SerialName("package") val file: PackageFile,
        val resetsAccess: Boolean,
        /** True when the project started from someone else's app. The platform is told, so it asks in stronger words. */
        val remix: Boolean = false,
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    @Serializable
    data class PackageFile(val fileId: String, val fileName: String, val bytes: Long, val sha256: String)

    @Serializable
    @SerialName("stopped")
    data class Stopped(
        override val id: Int,
        override val step: Step = Step.OTHER,
        val reason: StopReason = StopReason.FAILED,
        val text: String,
        val stillWorks: String? = null,
        override val yourTurn: Boolean = false,
    ) : BuilderEvent

    @Serializable
    enum class StopReason {
        @SerialName("cancelled") CANCELLED,
        @SerialName("declined") DECLINED,
        @SerialName("discarded") DISCARDED,
        @SerialName("limit") LIMIT,
        @SerialName("interrupted") INTERRUPTED,
        @SerialName("failed") FAILED,
    }

    /** From a newer builder. Kept only for its number. */
    @Serializable
    @SerialName("unknown")
    data class Unknown(
        override val id: Int,
        override val step: Step = Step.OTHER,
        override val yourTurn: Boolean = false,
    ) : BuilderEvent
}

/** Reads and writes the contract. New fields, event types and values from a newer builder do no harm. */
val ContractJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    serializersModule = SerializersModule {
        polymorphicDefaultDeserializer(BuilderEvent::class) { BuilderEvent.Unknown.serializer() }
    }
}
