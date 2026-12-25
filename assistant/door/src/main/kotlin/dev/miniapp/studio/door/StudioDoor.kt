package dev.miniapp.studio.door

import dev.miniapp.assistant.door.Door
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Names that both apps have to agree on for Studio.
 *
 * To install, the companion starts [INSTALL_CLASS] for a result, with a link to the package as the data, a
 * permission to read that link, [EXTRA_PACKAGE_ID], [EXTRA_VERSION] and, for a remix, [EXTRA_REMIX]. The platform reads the package once,
 * checks its own copy and asks the person. [EXTRA_ANSWER] holds a [StudioAnswer]. A result without one means
 * that it isn't known what happened, and the companion then asks [IStudioDoor.installed].
 */
object StudioDoor {
    /** Goes up when either side could misunderstand the other. */
    const val VERSION = 1

    const val SERVICE_CLASS = "dev.miniapp.platform.install.StudioDoorService"
    const val INSTALL_CLASS = "dev.miniapp.platform.install.InstallActivity"

    /** The one place that the platform reads a package from. */
    val PACKAGES_AUTHORITY = "${Door.COMPANION_PACKAGE}.packages"

    const val EXTRA_PACKAGE_ID = "packageId"
    const val EXTRA_VERSION = "version"

    /**
     * True when the app was made from someone else's app. The platform then asks about its own addresses in the
     * words for an app that wasn't made here. Left out, the app counts as the person's own, so a companion must set
     * this whenever it can't rule a remix out.
     */
    const val EXTRA_REMIX = "remix"
    const val EXTRA_ANSWER = "answer"
}

/** @property version the number that goes up with every version of the package. */
@Serializable
data class KnownApp(val packageId: String, val name: String, val version: Int)

@Serializable
enum class InstallResult {
    @SerialName("installed") INSTALLED,
    /** The person said no, or left the platform's screen. */
    @SerialName("declined") DECLINED,
    @SerialName("refused") REFUSED,
}

@Serializable
data class StudioAnswer(
    val result: InstallResult,
    val app: KnownApp? = null,
    val accessTurnedOff: Boolean = false,
    /** Why it was refused, in the platform's words for the person. */
    val message: String? = null,
)
