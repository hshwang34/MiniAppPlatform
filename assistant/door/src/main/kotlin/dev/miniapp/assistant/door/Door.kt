package dev.miniapp.assistant.door

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Names and limits that both apps have to agree on. */
object Door {
    /** Goes up when either side could misunderstand the other. */
    const val VERSION = 1

    // Test builds of the two apps know only each other. These are not constants, because the compiler would copy
    // a constant's value into libraries that have no test build of their own.
    val PLATFORM_PACKAGE = "dev.miniapp.platform" + BuildConfig.TEST_SUFFIX
    val COMPANION_PACKAGE = "dev.miniapp.companion" + BuildConfig.TEST_SUFFIX
    const val SERVICE_CLASS = "dev.miniapp.platform.assistant.AssistantDoorService"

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
    /** Nothing is saved yet. A [DoorDecision] follows. */
    @SerialName("waiting") WAITING,
    @SerialName("refused") REFUSED,
}

@Serializable
data class DoorResult(
    val status: DoorStatus,
    /** The MCP tool result. It can hold text from the app, which is data and not instructions. */
    val result: JsonObject? = null,
    /** Names the waiting change when asking for its outcome. It can't be used to approve anything. */
    val ticket: String? = null,
    val expiresInMillis: Long? = null,
    /** Only for the door's own reasons, never for what the platform found in saved data. */
    val code: String? = null,
    /** Why it was refused, in the platform's words. It can contain the app's name. */
    val message: String? = null,
)

@Serializable
enum class DoorOutcome {
    @SerialName("waiting") WAITING,
    @SerialName("approved") APPROVED,
    /**
     * Not approved. Also when the person tapped approve and the platform could not save it. Only the person is
     * told why, because the reason can say something about saved data that the assistant may not read.
     */
    @SerialName("declined") DECLINED,
    @SerialName("expired") EXPIRED,
    /** Android did not let the platform show its approval screen. */
    @SerialName("not_shown") NOT_SHOWN,
    /** The platform was restarted before the person decided, so it can never be saved. */
    @SerialName("not_saved") NOT_SAVED,
}

@Serializable
data class DoorDecision(val outcome: DoorOutcome)
