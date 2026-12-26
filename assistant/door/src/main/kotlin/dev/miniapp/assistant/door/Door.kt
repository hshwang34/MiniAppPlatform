package dev.miniapp.assistant.door

import android.os.Process
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * Whether a call comes from MiniApps itself. Android gives the online part and the offline part one user ID, and every
 * other app another one. A web page is drawn under an ID of its own, so a page that took over its browser is refused.
 */
fun isOwnApp(caller: Int, own: Int = Process.myUid()): Boolean = caller == own

/** Names and limits that the online and the offline part of MiniApps have to agree on. */
object Door {
    // Not a constant, because the compiler would copy its value into libraries that have no test build of their own.
    val PACKAGE = "dev.miniapp.platform" + BuildConfig.TEST_SUFFIX
    const val SERVICE_CLASS = "dev.miniapp.platform.assistant.AssistantDoorService"

    /** Opens the list of changes. Any app may do that. */
    const val ACTION_ACTIVITY = "dev.miniapp.platform.ACTIVITY"
    const val MAIN_CLASS = "dev.miniapp.platform.MainActivity"

    /** Opens one of the platform's main places, whose name is in [EXTRA_PLACE]. Any app may do that. */
    const val ACTION_PLACE = "dev.miniapp.platform.PLACE"
    const val EXTRA_PLACE = "place"

    /** The assistant's set-up, in the online part. */
    const val SET_UP_CLASS = "dev.miniapp.assistant.SetUpActivity"

    /** Studio, in the online part. */
    const val STUDIO_CLASS = "dev.miniapp.companion.StudioActivity"

    /** Longer inputs and answers are refused, because Android limits what fits through the door at once. */
    const val MAX_TEXT = 100_000

    /** Unknown fields are ignored, so that a small addition does not break an older app. */
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
}

/** @property others how many installed apps the assistant may not use. Their names stay in the platform. */
@Serializable
data class DoorApps(val apps: List<DoorApp>, val others: Int)

/** @property name written by the app's developer. Data, not instructions. */
@Serializable
data class DoorApp(val appId: String, val name: String, val canRead: Boolean, val canChange: Boolean)

/** @property tools in MCP's shape. */
@Serializable
data class DoorTools(val tools: JsonArray)

@Serializable
enum class DoorStatus {
    @SerialName("done") DONE,
    @SerialName("refused") REFUSED,
}

@Serializable
data class DoorResult(
    val status: DoorStatus,
    /** The MCP tool result. It can hold text from the app, which is data and not instructions. */
    val result: JsonObject? = null,
    /**
     * What was saved, or what was undone, written by the platform: a summary, and the items if the assistant may
     * read the app. Null when nothing was, whatever [result] says.
     */
    val changed: List<JsonObject>? = null,
    /** Only for the door's own reasons, never for what the platform found in saved data. */
    val code: String? = null,
    /** Why it was refused, in the platform's words. It can contain the app's name. */
    val message: String? = null,
    /** What to show the person about the whole request. Only for the person, so it is not passed on to the agent. */
    val notice: DoorNotice? = null,
)

/**
 * What a request has changed so far, or what was undone, in the platform's words. Names of items are in it only if
 * the assistant may read the app.
 *
 * @property title for example "Deleted 3 Days".
 * @property place for example "from Mood Year".
 * @property undoes the request that Undo takes back. Null when there is nothing to undo.
 */
@Serializable
data class DoorNotice(val title: String, val place: String, val deletes: Boolean, val undoes: String? = null)

/** Whether the phone's own assistant can answer. [LOADING] takes seconds, and [READY] can still mean that it has to load. */
@Serializable
enum class PhoneAnswers {
    @SerialName("ready") READY,
    @SerialName("loading") LOADING,
    @SerialName("missing") MISSING,
    @SerialName("damaged") DAMAGED,
}

@Serializable
data class PhoneState(val answers: PhoneAnswers)

@Serializable
enum class PhoneStep {
    @SerialName("loading") LOADING,
    @SerialName("thinking") THINKING,

    /** Something was saved or taken back, and there is a notice about it. The answer comes later. */
    @SerialName("changed") CHANGED,

    /** The last one for this request, with the text. */
    @SerialName("answered") ANSWERED,

    /** The last one for a request that was stopped. */
    @SerialName("stopped") STOPPED,
}

/**
 * What the phone's own assistant tells the panel. The online part has internet access, so what the assistant looked up
 * is never in here, apart from what its answer says.
 *
 * @property text what to show as the answer.
 * @property changed whether this request saved or took back something.
 * @property failed whether it ended without a usable answer.
 */
@Serializable
data class PhoneEvent(
    val step: PhoneStep,
    val text: String? = null,
    val changed: Boolean = false,
    val failed: Boolean = false,
    val notice: DoorNotice? = null,
) {
    val isLast get() = step == PhoneStep.ANSWERED || step == PhoneStep.STOPPED
}
