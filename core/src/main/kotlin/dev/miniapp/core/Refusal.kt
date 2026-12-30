package dev.miniapp.core

enum class RefusalCode {
    PACKAGE_DAMAGED,
    PACKAGE_TOO_LARGE,
    PACKAGE_UNSAFE_PATH,
    PACKAGE_DUPLICATE_FILE,
    PACKAGE_UNLISTED_FILE,
    PACKAGE_MISSING_FILE,
    PACKAGE_CHANGED_FILE,
    PACKAGE_BAD_SIGNATURE,
    PACKAGE_UNSAFE_PAGE,
    PACKAGE_BAD_MANIFEST,
    PACKAGE_OLDER_VERSION,
    PACKAGE_SAME_VERSION,
    PACKAGE_OTHER_SIGNER,
    PACKAGE_NAME_TAKEN,
    APP_NOT_FOUND,
    APP_UPDATED,
    APP_ACCESS_MISSING,
    /** The person said "Not now" or switched it off: a block, a health type or this app's notifications. */
    ACCESS_OFF,
    /** Asked from a page that nobody sees, such as one that runs a tool. */
    NEEDS_SCREEN,
    ASSISTANT_READ_OFF,
    ASSISTANT_CHANGE_OFF,
    ASSISTANT_ACCESS_CHANGED,
    TOOL_NOT_FOUND,
    TOOL_READ_ONLY,
    TOOL_TIMED_OUT,
    TOOL_FAILED,
    SESSION_CLOSED,
    INVALID_INPUT,
    LIMIT_REACHED,
    RECORD_NOT_FOUND,
    RECORD_CHANGED,
    /** Another item already has the values that must be unique. */
    ITEM_EXISTS,
    CHANGE_NOT_WAITING,
    CHANGE_EXPIRED,
    CHANGE_ALREADY_SAVED,
    UNDO_NOT_POSSIBLE,
    PHONE_UNSUPPORTED,
    /** Android's own permission or switch is off, such as notifications or Health Connect access. */
    PHONE_SETTING_OFF,
    /** No network, and nothing in the app's cache that may still be shown. */
    OFFLINE,
    /** The online part gave no answer, or the service gave an error or something unreadable. */
    SERVICE_FAILED,
    /** The assistant changes nothing while nobody can see it. */
    PHONE_LOCKED,
}

/**
 * A refused request.
 *
 * @property code for the platform and the app's own screen. It can reveal saved data, so an assistant never gets it.
 * @property message written for the person using the phone.
 * @property forAssistant the only part an assistant may be given. It can say more or less than [message].
 * @property retryAfterSeconds with [RefusalCode.LIMIT_REACHED], when it is known how long to wait.
 */
class Refusal(
    val code: RefusalCode,
    override val message: String,
    cause: Throwable? = null,
    val forAssistant: String = message,
    val retryAfterSeconds: Int? = null,
) : Exception(message, cause) {
    companion object {
        /** All an assistant hears when the reason would reveal saved data that it may not read. */
        const val NOT_SAVED = "This could not be saved. The person can see why by doing it in the app."
    }
}

internal fun refuse(code: RefusalCode, message: String): Nothing = throw Refusal(code, message)

/** @param name of the value in the message that a page sent. */
internal fun wrongInput(name: String, expected: String): Nothing =
    refuse(RefusalCode.INVALID_INPUT, "\"$name\" must be $expected.")
