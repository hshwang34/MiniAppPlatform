package dev.miniapp.catalog

import java.math.RoundingMode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Every block a mini-app may ask to use: a phone feature or an outside service. The platform, the online part and the
 * builder read the same file, so they can't disagree about what an operation takes and returns.
 */
class Catalog private constructor(
    private val known: List<Block>,
    /** False until a web address of an app's own is finished and tested. Then a manifest that asks for one is refused. */
    val ownAddresses: Boolean,
) {
    /**
     * The blocks that are released. One that is not finished and tested is in the file, and for every app, check and
     * screen it is not there.
     */
    val blocks: List<Block> = known.filter { it.released }

    private val byName = blocks.associateBy { it.name }

    /**
     * For tests only: this catalog with every block released and own addresses switched on, so that the rules for
     * what is not released yet stay tested.
     */
    fun withEverythingReleased(): Catalog = Catalog(known.map { it.copy(released = true) }, ownAddresses = true)

    fun block(name: String): Block? = byName[name]

    fun operation(block: String, operation: String): Operation? = byName[block]?.operation(operation)

    companion object {
        /** The catalog that this build was made with. It is read and checked once. */
        val standard: Catalog by lazy { parse(checkNotNull(resource("catalog.json")) { "catalog.json is missing" }) }

        /**
         * Reads a catalog and checks all of it, so that a mistake in one entry can't weaken a check later.
         *
         * @throws IllegalArgumentException that names the first problem.
         */
        fun parse(text: String): Catalog {
            val element = json.parseToJsonElement(text)
            Schemas.catalog.firstProblem(element)?.let { wrong(it) }
            val file = json.decodeFromJsonElement<CatalogFile>(element)
            val blocks = file.blocks
            if (blocks.distinctBy { it.name }.size != blocks.size) wrong("two blocks have the same name")
            if (blocks.distinctBy { it.title.lowercase() }.size != blocks.size) wrong("two blocks have the same title")
            // What is not released yet is checked too, so that switching it on can't bring in a mistake.
            blocks.forEach(::checkBlock)
            return Catalog(blocks, file.ownAddresses)
        }

        private fun checkBlock(block: Block) {
            block.creditUrl?.let {
                if (!isPlainLink(it)) wrong("${block.name}: creditUrl is not a plain https address")
            }
            val operations = block.operations
            if (operations.distinctBy { it.name }.size != operations.size) wrong("${block.name} has an operation twice")
            if (operations.distinctBy { it.title.lowercase() }.size != operations.size) {
                wrong("${block.name} has two operations with the same title")
            }
            for (operation in operations) {
                val place = "${block.name}.${operation.name}"
                for ((part, schema) in listOf("params" to operation.params, "result" to operation.result)) {
                    Schemas.allowedKeywords.firstProblem(schema)?.let { wrong("$place $part: $it") }
                    looseEnd(schema, part)?.let { wrong("$place: $it") }
                }
                val values = operation.params["properties"] as JsonObject
                for (name in operation.positions.keys) {
                    if ((values[name] as? JsonObject)?.get("type") != JsonPrimitive("number")) {
                        wrong("$place: the position $name is not a number in params")
                    }
                }
                if (operation.text != holdsText(operation.result)) {
                    wrong("$place: \"text\" must say whether the result holds text from outside")
                }
                if ((operation.usableFor ?: 0) < (operation.freshFor ?: 0)) wrong(
                    "$place: usableFor is less than freshFor",
                )
            }
        }

        /**
         * True for an address that leads to one site and carries nothing: https, a host that is a name and not a
         * number, no port, no name before the host, no query and nothing after a hash. Checked here as well as by the
         * schema, and by other code than a pattern, because a person taps this link on the access screen.
         */
        internal fun isPlainLink(address: String): Boolean {
            val parsed = try {
                java.net.URI(address)
            } catch (_: java.net.URISyntaxException) {
                return false
            }
            val host = parsed.host ?: return false
            val labels = host.split('.')
            return parsed.scheme == "https" && parsed.rawAuthority == host && parsed.port == -1 &&
                parsed.rawQuery == null && parsed.rawFragment == null && parsed.rawUserInfo == null &&
                host == host.lowercase() && labels.size >= 2 && labels.all { LABEL.matches(it) } &&
                // The last part of a real name starts with a letter. A number there would be an address of a machine.
                labels.last().first().isLetter() &&
                !parsed.rawPath.isNullOrEmpty() && PATH.matches(parsed.rawPath) && ".." !in parsed.rawPath &&
                "//" !in parsed.rawPath && address == parsed.toString()
        }

        private val LABEL = Regex("[a-z0-9]([a-z0-9-]*[a-z0-9])?")
        private val PATH = Regex("/[A-Za-z0-9._~/-]*")

        /** Describes the first place where unnamed fields or a value of any size would fit, or returns null. */
        private fun looseEnd(schema: JsonObject, place: String): String? {
            val fixed = "enum" in schema || "const" in schema
            return when ((schema["type"] as JsonPrimitive).content) {
                "object" -> {
                    val fields = schema["properties"] as? JsonObject
                    if (fields == null || schema["additionalProperties"] != JsonPrimitive(false)) {
                        "$place allows fields that it doesn't name"
                    } else {
                        fields.firstNotNullOfOrNull { (name, field) -> looseEnd(field as JsonObject, "$place.$name") }
                    }
                }
                "array" -> {
                    val items = schema["items"] as? JsonObject
                    if (items == null || "maxItems" !in schema) "$place has no longest length" else looseEnd(
                        items,
                        place,
                    )
                }
                "string" ->
                    if (fixed || "format" in schema || "maxLength" in schema) null else "$place has no longest length"
                "boolean" -> null
                else -> if (fixed || "minimum" in schema && "maximum" in schema) null
                else "$place has no smallest and largest value"
            }
        }

        /** True when a value could hold words that someone outside chose. A day, a time and a fixed word can't. */
        private fun holdsText(schema: JsonObject): Boolean = when ((schema["type"] as JsonPrimitive).content) {
            "object" -> (schema["properties"] as? JsonObject).orEmpty().values.any { holdsText(it as JsonObject) }
            "array" -> (schema["items"] as? JsonObject)?.let(::holdsText) == true
            "string" -> "enum" !in schema && "const" !in schema && "format" !in schema
            else -> false
        }

        private fun wrong(problem: String): Nothing =
            throw IllegalArgumentException("The catalog is not valid: $problem")
    }
}

@Serializable
private class CatalogFile(val ownAddresses: Boolean, val blocks: List<Block>)

@Serializable
enum class BlockKind {
    /** Asked through the online part, which has the internet. */
    @SerialName("service") SERVICE,

    /** Answered by the platform itself. */
    @SerialName("phone") PHONE,
}

/**
 * @property service who runs it, as the question names them. Null for a phone block.
 * @property hosts the only hosts the online part may ask. For the question and a test: the request itself is code.
 * @property credit what an app must show beside the data.
 * @property creditUrl where the credit leads, for the platform's access screen. Nothing is ever fetched from it.
 * @property auth `none` for now.
 * @property isPrivate true when what it reads is about the person, such as health. An app that declares it is a private app.
 * @property consent when it goes up, every grant for the block asks again.
 * @property maxDays the longest period an app may ask for. Null for a block that doesn't read days back.
 * @property released false until the block is finished and tested. [Catalog.blocks] leaves it out until then.
 */
@Serializable
data class Block(
    val name: String,
    val kind: BlockKind,
    val title: String,
    val service: String? = null,
    val hosts: List<String> = emptyList(),
    val credit: String? = null,
    val creditUrl: String? = null,
    val auth: String? = null,
    @SerialName("private") val isPrivate: Boolean,
    val consent: Int,
    val maxDays: Int? = null,
    val operations: List<Operation>,
    val released: Boolean,
) {
    fun operation(name: String): Operation? = operations.find { it.name == name }
}

/**
 * @property says one sentence of the platform for the question: what is sent or read.
 * @property params the JSON Schema of the values an app gives.
 * @property result the JSON Schema of the answer.
 * @property positions the values that are a position, with the decimals each is rounded to.
 * @property text true when the answer holds text from outside.
 * @property live true when it keeps sending, such as a moving position.
 * @property freshFor seconds an answer is served from the app's cache. Null for a phone block, which is never cached.
 * @property usableFor seconds an answer may still be shown offline.
 * @property perHour requests that are really made for one app in an hour.
 */
@Serializable
data class Operation(
    val name: String,
    val title: String,
    val says: String,
    val params: JsonObject,
    val result: JsonObject,
    val positions: Map<String, Int> = emptyMap(),
    val text: Boolean,
    val live: Boolean,
    val freshFor: Int? = null,
    val usableFor: Int? = null,
    val perHour: Int,
    val perDay: Int,
) {
    private val takes by lazy { Schemas.of(params) }
    private val gives by lazy { Schemas.of(result) }

    /** Describes the first problem, or returns null when an app may give these values. */
    fun problemWith(values: JsonObject): String? =
        takes.firstProblem(values) ?: values.entries.firstNotNullOfOrNull { (name, value) ->
            // A schema here can't say this, and a text that an app gives is sent on to a service.
            val text = (value as? JsonPrimitive)?.takeIf { it.isString && isFreeText(name) }?.content
            if (text == null || isOneLine(text)) null else "$name must be one line of text that can be read"
        }

    /** True for a value that holds words of the app's choosing. A day, a time and a fixed word are checked by the schema. */
    private fun isFreeText(name: String): Boolean {
        val schema = (params["properties"] as? JsonObject)?.get(name) as? JsonObject ?: return false
        return schema["type"] == JsonPrimitive("string") && "format" !in schema && "enum" !in schema &&
            "const" !in schema
    }

    /**
     * The values to use in place of the app's: each position made as coarse as the catalog says, so that an exact spot
     * is never sent. Call it after [problemWith].
     */
    fun rounded(values: JsonObject): JsonObject = JsonObject(
        values.mapValues { (name, value) ->
            val decimals = positions[name]
            // Read as a plain number first. A text such as 1e-500000000 fits every range, and rounding it exactly
            // would need more memory than the phone has.
            val number = (value as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf {
                it.isFinite()
            }
            if (decimals == null || number == null) value
            else JsonPrimitive(number.toBigDecimal().setScale(decimals, RoundingMode.HALF_EVEN).toDouble())
        },
    )

    /**
     * Describes the first problem with an answer, or returns null when it fits. An answer with a problem must be
     * refused whole. Nothing is cut out to make it fit, because then nobody would notice that a service changed.
     */
    fun problemWithAnswer(data: JsonElement): String? = gives.firstProblem(data)
}
