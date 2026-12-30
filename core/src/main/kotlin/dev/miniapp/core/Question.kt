package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.Operation

/** One question of the platform. The words are the platform's. Only [app]'s name and a reason come from the app. */
sealed interface Question {
    val app: InstalledApp

    /**
     * "Let … use …?" for a block of the catalog.
     *
     * @property operations what is asked about now, in the catalog's order. For health, the types to tick.
     * @property days for a block that reads days back: how many days before the person's yes.
     * @property alsoUses the listed services the app uses, for the line that says where the data can go.
     * @property alsoReads for a listed service: the private kinds the app has held or may read, such as
     * `location.current`, for the line that says what can go to the service.
     * @property hasOwnAddress then [SendPrivate] follows on its own. The line about [alsoUses] is shown all the same.
     */
    data class UseBlock(
        override val app: InstalledApp,
        val block: Block,
        val operations: List<Operation>,
        val reason: String,
        val days: Int?,
        val alsoUses: List<Block>,
        val hasOwnAddress: Boolean,
        val alsoReads: List<String> = emptyList(),
    ) : Question

    /** @property chosenBySomeoneElse adds "Someone else chose this address." */
    data class UseAddress(
        override val app: InstalledApp,
        val addresses: List<String>,
        val reason: String,
        val chosenBySomeoneElse: Boolean,
    ) : Question

    /**
     * Private data and an own address together. Always asked on its own. [Answer.allowed] means "Allow sending", and
     * anything else "Keep them apart".
     *
     * @property kinds everything a yes would cover: what the app has been able to read, such as `health.sleep`, and
     * what it is about to get.
     * @property covered the part of [kinds] that the person said yes to before. Empty at the first time.
     * @property readsNow false when all of that was switched off since. The app may still hold copies.
     */
    data class SendPrivate(
        override val app: InstalledApp,
        val addresses: List<String>,
        val kinds: Set<String>,
        val readsNow: Boolean,
        val covered: Set<String> = emptySet(),
    ) : Question
}

/**
 * @property operations what the person ticked. Null means all that was asked.
 * @property choice for location: `approximate` or `precise`.
 */
data class Answer(val allowed: Boolean, val operations: Set<String>? = null, val choice: String? = null) {
    companion object {
        val NOT_NOW = Answer(allowed = false)
    }
}

/** Shows a question of the platform. Its protections, such as ignoring early touches, belong to whoever draws it. */
fun interface Asker {
    /**
     * Returns when the person has answered. Closing the question is [Answer.NOT_NOW]. The gateway asks one question at
     * a time for an app. When the wait is cancelled, the question must go away.
     */
    suspend fun ask(question: Question): Answer
}
