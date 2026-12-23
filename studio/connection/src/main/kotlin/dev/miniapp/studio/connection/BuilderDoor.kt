package dev.miniapp.studio.connection

/**
 * Finds the builder and makes sure that it is the right one. The form of the code, its check character and the
 * proof belong to the contract, so they are known only behind this interface.
 */
interface BuilderDoor {
    /** The token in a code that was typed or pasted, or null when the check character shows a mistake. */
    fun read(code: String): PairingToken?

    /**
     * Asks whoever answers to prove that it knows [token]. The token itself is never sent for this. Always
     * returns an answer, also when nothing can be reached.
     */
    suspend fun check(token: PairingToken): DoorAnswer

    /**
     * A connection that sends the token only over a connection whose other end has just proved that it knows it.
     * It fails with [BuilderProblem.NotPaired] when there is no token, or when the proof is wrong.
     *
     * @param token asked again for every request, because pairing can change at any time.
     */
    fun connect(token: suspend () -> PairingToken?): BuilderConnection
}

enum class DoorAnswer {
    /** It proved that it knows the token. */
    PROVEN,

    /** It speaks like the builder, but its proof doesn't fit the token. */
    OTHER_CODE,

    /** Nothing answered. */
    NOT_FOUND,

    /** Something answered that isn't the builder, or is a version that this app doesn't know. */
    SOMETHING_ELSE,
}

/** A secret. It never shows itself, so that it can't end up in a log by accident. */
class PairingToken(val secret: String) {
    override fun toString() = "PairingToken(hidden)"
    override fun equals(other: Any?) = other is PairingToken && other.secret == secret
    override fun hashCode() = 0
}
