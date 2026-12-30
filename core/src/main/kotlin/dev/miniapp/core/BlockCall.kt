package dev.miniapp.core

import dev.miniapp.catalog.Block
import dev.miniapp.catalog.Operation
import java.time.LocalDate
import kotlinx.serialization.json.JsonObject

/** One call of a block, already checked against what the app declared and what the catalog allows. */
internal class BlockCall private constructor(
    private val app: InstalledApp,
    private val asked: AccessRequest,
    val block: Block,
    val operation: Operation,
    val values: JsonObject,
    private val outside: Outside,
    private val clock: Clock,
) {
    val what = "${block.name}.${operation.name}"

    fun toPhone(grant: Grant?) = PhoneRequest(operation.name, values, grant?.choice, firstDay(grant), grant?.kept)

    /** The days of a period must be real days, end today at the latest and not before they start. */
    private fun requireDays() {
        val today = outside.dayOf(clock.wallMillis())
        val from = day("from")
        val to = day("to")
        if (to != null && to.isAfter(today) || from != null && to != null && from.isAfter(to)) {
            refuse(RefusalCode.INVALID_INPUT, "The days must end today at the latest, and not before they start.")
        }
    }

    /**
     * The first day the app may read with this operation, for a block that reads days back: as many days as the app
     * declared before the person's yes to it. Refuses a period that starts earlier.
     *
     * @param grant the person's yes as it stands now.
     */
    fun firstDay(grant: Grant?): LocalDate? {
        val longest = block.maxDays ?: return null
        if (grant == null) return null
        requireDays()
        val first = outside.dayOf(grant.decidedAt(operation.name)).minusDays((asked.days ?: longest).toLong())
        val from = day("from")
        if (from != null && from.isBefore(first)) {
            refuse(RefusalCode.INVALID_INPUT, "${app.name} may read this from $first on, not earlier.")
        }
        return first
    }

    /** Null when the value is not there. One that is there and is no real day is refused. */
    private fun day(name: String): LocalDate? = values.text(name)?.let {
        try {
            LocalDate.parse(it)
        } catch (_: Exception) {
            refuse(RefusalCode.INVALID_INPUT, "\"$name\" must be a day such as 2026-07-16.")
        }
    }

    companion object {
        private const val MAX_VALUES_BYTES = 2 * 1024

        /** @param params what the page sent. */
        fun of(params: JsonObject, scope: AppScope, outside: Outside, clock: Clock): BlockCall {
            val name = params.text("block") ?: wrongInput("block", "text")
            val operationName = params.text("operation") ?: wrongInput("operation", "text")
            val given = params["params"] as? JsonObject ?: wrongInput("params", "an object")
            val asked = scope.manifest.block(name)?.takeIf { operationName in it.operations }
            val block = outside.catalog.block(name)
            val operation = block?.operation(operationName)
            if (asked == null || block == null || operation == null) {
                throw notDeclared(scope.app.name, "$name.$operationName")
            }
            if (given.sizeBytes() > MAX_VALUES_BYTES) refuse(RefusalCode.INVALID_INPUT, "These values are too long.")
            operation.problemWith(given)?.let {
                refuse(RefusalCode.INVALID_INPUT, "${operation.title} can't use these values. $it")
            }
            // From here on only the rounded values exist, so an exact spot can neither be sent nor kept. And every
            // number is in its one plain form, so that nothing of how the page wrote it reaches the key of what is
            // kept, the log or the service.
            val values = canonical(operation.rounded(given)) as JsonObject
            return BlockCall(scope.app, asked, block, operation, values, outside, clock).also {
                if (block.maxDays != null) it.requireDays()
            }
        }
    }
}
