package dev.miniapp.studio.connection

/**
 * Finds the builder and makes sure that it is the right one. The form of the code, the proof and the certificate
 * belong to the contract, so they are known only behind this interface.
 */
interface BuilderDoor {
    /** The token in a code that was typed or pasted, or null when there is a mistake in it. */
    fun read(code: String): PairingToken?

    /**
     * For a new code: asks whoever answers to prove that it knows [token], and to be the one that this phone is
     * connected to. The token itself is not sent. Always returns an answer, also when nothing can be reached.
     */
    suspend fun meet(token: PairingToken): DoorAnswer

    /** Asks whether the builder that this phone is paired with is there and still accepts it. */
    suspend fun check(builder: KnownBuilder): DoorAnswer

    /**
     * A connection that sends nothing to anyone but the paired builder. It fails with [BuilderProblem.NotPaired]
     * when there is none, or when another one answers.
     *
     * @param builder asked again for every request, because pairing can change at any time.
     */
    fun connect(builder: suspend () -> KnownBuilder?): BuilderConnection

    /** Ends everything that is still open, because the pairing changed. */
    fun disconnect()
}

sealed interface DoorAnswer {
    class Proven(val builder: KnownBuilder) : DoorAnswer

    /** Something answered that doesn't belong to this code: the builder with a new code, or something else. */
    data object OtherCode : DoorAnswer

    /** Nothing answered. */
    data object NotFound : DoorAnswer

    /** Something answered that isn't the builder, or is a version that this app doesn't know. */
    data object SomethingElse : DoorAnswer
}

/** A secret. It never shows itself, so that it can't end up in a log by accident. */
class PairingToken(val secret: String) {
    override fun toString() = "PairingToken(hidden)"
    override fun equals(other: Any?) = other is PairingToken && other.secret == secret
    override fun hashCode() = 0
}

/** The builder that proved itself. The two belong together: the token goes only to the owner of the certificate. */
data class KnownBuilder(val token: PairingToken, val fingerprint: String)
