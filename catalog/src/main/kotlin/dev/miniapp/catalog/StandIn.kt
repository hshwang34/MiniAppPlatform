package dev.miniapp.catalog

import java.time.Clock
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * The made-up answers of one operation, from `schema/stand-ins/`. Checks, tests and trials use them, so that none ever
 * goes live or reads real health data. `schema/stand-in.schema.json` describes the files.
 */
@Serializable
class StandIn private constructor(
    val block: String,
    val operation: String,
    private val cases: Map<String, Case>,
    /** What a reader of the file should know, such as that the operation returns no text. */
    val about: String? = null,
) {
    val caseNames: Set<String> get() = cases.keys

    /**
     * One case, with every day such as `$today-1` counted from the day that [clock] shows. Null when the file has no
     * such case.
     */
    fun case(name: String, clock: Clock): Case? {
        val case = cases[name] ?: return null
        val today = LocalDate.now(clock)
        return case.copy(data = case.data?.let { fill(it, today) as JsonObject })
    }

    /**
     * Either [data], or the [refusal] an app is given instead: the name of a reason such as `OFFLINE`.
     *
     * @property retryAfterSeconds only with `LIMIT_REACHED`.
     */
    @Serializable
    data class Case(val data: JsonObject? = null, val refusal: String? = null, val retryAfterSeconds: Int? = null)

    companion object {
        const val OK = "ok"
        const val EMPTY = "empty"
        const val OFFLINE = "offline"
        const val LIMITED = "limited"
        const val FAILED = "failed"
        const val HOSTILE = "hostile"

        /** The cases every operation has. */
        val EVERY = listOf(OK, EMPTY, OFFLINE, LIMITED, FAILED, HOSTILE)

        private val day = Regex("""\${'$'}today(?:([+-])(\d{1,3}))?""")

        /** The stand-in that is packed with this build, or null when the operation has none. */
        fun of(block: String, operation: String): StandIn? = resource("stand-ins/$block.$operation.json")?.let(::parse)

        /** @throws IllegalArgumentException when the text is not a stand-in file. */
        fun parse(text: String): StandIn {
            val element = json.parseToJsonElement(text)
            Schemas.standIn.firstProblem(element)?.let {
                throw IllegalArgumentException("The stand-in is not valid: $it")
            }
            return json.decodeFromJsonElement(element)
        }

        private fun fill(value: JsonElement, today: LocalDate): JsonElement = when {
            value is JsonObject -> JsonObject(value.mapValues { fill(it.value, today) })
            value is JsonArray -> JsonArray(value.map { fill(it, today) })
            value is JsonPrimitive && value.isString -> JsonPrimitive(
                day.replace(value.content) { found ->
                    val days = found.groupValues[2].toLongOrNull() ?: 0
                    today.plusDays(if (found.groupValues[1] == "-") -days else days).toString()
                },
            )
            else -> value
        }
    }
}
