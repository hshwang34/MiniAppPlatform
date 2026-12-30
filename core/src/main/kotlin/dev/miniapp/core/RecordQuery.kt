package dev.miniapp.core

import java.text.Normalizer
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * A top-level field that can be searched and sorted. Lists and groups can't.
 *
 * Inputs that belong to the platform contain a hyphen or start with an underscore. A field name can do
 * neither, so the two never clash.
 */
internal class SearchField private constructor(
    val name: String,
    private val schema: JsonObject,
    private val kind: Kind,
) {
    private enum class Kind { TEXT, DATE, DATE_TIME, NUMBER, YES_OR_NO }

    private val title = schema["title"].textOrNull() ?: name
    private val hasOptions = "enum" in schema

    /** The tool inputs for this field. */
    fun inputs(): Map<String, JsonObject> = buildMap {
        put(name, input(title))
        if (hasOptions) return@buildMap
        when (kind) {
            Kind.TEXT -> put("$name-contains", input("$title contains", "Capital letters don't matter."))
            Kind.NUMBER -> {
                put("$name-min", input("$title at least"))
                put("$name-max", input("$title at most"))
            }
            Kind.DATE, Kind.DATE_TIME -> {
                val example = if (kind == Kind.DATE) "2026-01-31" else "2026-01-31T09:00:00Z"
                put("$name-from", input("$title from", "For example $example."))
                put("$name-to", input("$title to", "For example $example. This is included."))
            }
            Kind.YES_OR_NO -> Unit
        }
    }

    private fun input(title: String, description: String? = null) = buildJsonObject {
        for (keyword in listOf("type", "format", "enum")) schema[keyword]?.let { put(keyword, it) }
        put("title", title)
        if (description != null) put("description", description)
    }

    /** The checks that [arguments] ask for on this field. */
    fun filters(arguments: JsonObject): List<(JsonObject) -> Boolean> = buildList {
        (arguments[name] as? JsonPrimitive)?.let { wanted -> add { same(it[name], wanted) } }
        (arguments["$name-contains"] as? JsonPrimitive)?.let { wanted ->
            val part = composed(wanted.content)
            add { data -> data[name].textOrNull()?.let { composed(it).contains(part, ignoreCase = true) } == true }
        }
        for (name in listOf("$name-min", "$name-from")) bound(arguments, name) { it >= 0 }
        for (name in listOf("$name-max", "$name-to")) bound(arguments, name) { it <= 0 }
    }

    private fun MutableList<(JsonObject) -> Boolean>.bound(
        arguments: JsonObject,
        input: String,
        fits: (Int) -> Boolean,
    ) {
        val limit = arguments[input]?.let(::key) ?: return
        add { data -> key(data[name])?.let { fits(compareKeys(it, limit)) } == true }
    }

    private fun same(value: JsonElement?, wanted: JsonPrimitive): Boolean =
        if (kind == Kind.TEXT) value.textOrNull() == wanted.content
        else key(value).let { it != null && it == key(wanted) }

    /** What to sort by: a [String] or a [Double], always the same one for a field. Null when there is no value. */
    fun key(value: JsonElement?): Any? {
        if (value !is JsonPrimitive || value.isString != (kind != Kind.NUMBER && kind != Kind.YES_OR_NO)) return null
        return when (kind) {
            Kind.TEXT -> sortText(value.content)
            Kind.DATE -> value.content.takeIf { it.length == DATE_LENGTH }
            Kind.DATE_TIME -> try {
                OffsetDateTime.parse(value.content.uppercase()).toInstant().toEpochMilli().toDouble()
            } catch (_: DateTimeParseException) {
                null
            }
            Kind.NUMBER -> value.content.toDoubleOrNull()?.takeIf { it.isFinite() }
            Kind.YES_OR_NO -> value.booleanOrNull?.let { if (it) 1.0 else 0.0 }
        }
    }

    fun keyFromCursor(value: JsonPrimitive?): Any? {
        if (value == null) return null
        val sortsAsText = kind == Kind.TEXT || kind == Kind.DATE
        val key: Any? =
            if (sortsAsText) value.textOrNull() else value.content.toDoubleOrNull()?.takeIf { it.isFinite() }
        return key ?: refuse(RefusalCode.INVALID_INPUT, "This cursor is not valid. Start from the beginning.")
    }

    companion object {
        private const val DATE_LENGTH = 10

        /** Longer texts that start the same are sorted by time. This keeps cursors short. */
        private const val SORTED_CHARS = 100

        fun of(type: DataType): List<SearchField> = type.properties.mapNotNull { (name, schema) ->
            val kind = when (schema["type"].textOrNull()) {
                "string" -> when (schema["format"].textOrNull()) {
                    "date" -> Kind.DATE
                    "date-time" -> Kind.DATE_TIME
                    else -> Kind.TEXT
                }
                "number", "integer" -> Kind.NUMBER
                "boolean" -> Kind.YES_OR_NO
                else -> return@mapNotNull null
            }
            SearchField(name, schema, kind)
        }

        /** Encoding and decoding replaces broken characters, which a cursor could not carry. */
        private fun sortText(text: String) =
            composed(text.take(SORTED_CHARS)).lowercase().encodeToByteArray().decodeToString()

        /** One spelling for letters that can be stored in two ways, such as é. */
        private fun composed(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)
    }
}

private fun compareKeys(a: Any, b: Any): Int =
    if (a is String && b is String) a.compareTo(b) else (a as Double).compareTo(b as Double)

/** What a find tool was asked for. The arguments have already been checked against [inputSchema]. */
internal class RecordQuery(val type: DataType, arguments: JsonObject) {
    private val fields = SearchField.of(type)
    private val filters = fields.flatMap { it.filters(arguments) }
    private val sortField = fields.find { it.name == arguments[SORT].textOrNull() }
    private val ascending = arguments[ORDER].textOrNull() == ASCENDING
    private val fingerprint = fingerprint(
        type.name + JsonObject((arguments - LIMIT - CURSOR).toSortedMap()).toString(),
    )
    private val cursor = arguments[CURSOR].textOrNull()?.let { Cursor.decode(it, fingerprint) }
    private val start = cursor?.let { Place(sortField?.keyFromCursor(it.key), it.position) }

    val limit = (arguments[LIMIT] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: DEFAULT_LIMIT

    /** The order the store already uses, so reading can start at the cursor and stop when the page is full. */
    private val storeOrder = sortField == null && !ascending

    private class Place(val key: Any?, val position: RecordPosition)

    private fun placeOf(record: Record) =
        Place(sortField?.key(record.data[sortField.name]), RecordPosition(record.createdAt, record.id))

    /** Records without a value come last, and equal values are sorted newest first. */
    private val order = Comparator<Place> { a, b ->
        val byKey = when {
            a.key == null || b.key == null -> (a.key == null).compareTo(b.key == null)
            else -> compareKeys(a.key, b.key).let { if (ascending) it else -it }
        }
        if (byKey != 0) return@Comparator byKey
        val byTime = compareValuesBy(a.position, b.position, { it.createdAt }, { it.id })
        if (sortField == null && ascending) byTime else -byTime
    }

    /** Looks at each record of the type at most once and holds only a few in memory. */
    suspend fun run(tx: ReadTransaction, appId: String): RecordPage {
        val stamp = tx.stamp(appId)
        val best = mutableListOf<Pair<Place, Record>>()
        fun trim() {
            best.sortWith { a, b -> order.compare(a.first, b.first) }
            while (best.size > limit + 1) best.removeLast()
        }
        var from = if (storeOrder && start != null) start.position else RecordPosition.START
        while (true) {
            val batch = tx.records(appId, type.name, BATCH, from)
            for (record in batch) {
                if (filters.any { !it(record.data) }) continue
                val place = placeOf(record)
                if (start == null || order.compare(place, start) > 0) best += place to record
            }
            if (best.size > limit + BATCH) trim()
            if (batch.size < BATCH || storeOrder && best.size > limit) break
            from = batch.last().let { RecordPosition(it.createdAt, it.id) }
        }
        trim()

        // One record always fits, because it can't be larger than the whole page.
        var bytes = 0
        val shown = best.take(limit).takeWhile { (_, record) ->
            bytes += record.sizeBytes
            bytes <= MAX_RESULT_BYTES
        }
        val last = shown.lastOrNull()?.first
        val next = if (last == null || shown.size == best.size) null else Cursor(
            fingerprint,
            last.key?.let { if (it is Double) JsonPrimitive(it) else JsonPrimitive(it as String) },
            last.position.createdAt,
            last.position.id,
            cursor?.stamp ?: stamp,
        ).encode()
        return RecordPage(shown.map { it.second }, next, cursor != null && cursor.stamp != stamp)
    }

    companion object {
        private const val SORT = "_sort"
        private const val ORDER = "_order"
        private const val LIMIT = "_limit"
        private const val CURSOR = FoundItems.CURSOR
        private const val CREATED = "_created"
        private const val ASCENDING = "ascending"
        private const val DEFAULT_LIMIT = 20
        const val MAX_LIMIT = 50
        const val MAX_RESULT_BYTES = RecordWriter.MAX_RECORD_BYTES
        private const val BATCH = 200

        fun inputSchema(type: DataType): JsonObject {
            val fields = SearchField.of(type)
            return buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    for (field in fields) for ((name, input) in field.inputs()) put(name, input)
                    putJsonObject(SORT) {
                        put("type", "string")
                        put("title", "Sort by")
                        put("description", "$CREATED is the time it was added, which is the default.")
                        put("enum", JsonArray((listOf(CREATED) + fields.map { it.name }).map(::JsonPrimitive)))
                    }
                    putJsonObject(ORDER) {
                        put("type", "string")
                        put("title", "Order")
                        put("description", "Descending is the default, so the newest or highest comes first.")
                        putJsonArray("enum") {
                            add(JsonPrimitive(ASCENDING))
                            add(JsonPrimitive("descending"))
                        }
                    }
                    putJsonObject(LIMIT) {
                        put("type", "integer")
                        put("title", "Most results")
                        put("description", "Up to $MAX_LIMIT. The default is $DEFAULT_LIMIT.")
                        put("minimum", 1)
                        put("maximum", MAX_LIMIT)
                    }
                    putJsonObject(CURSOR) {
                        put("type", "string")
                        put("title", "Continue from")
                        put("description", "The nextCursor of the last result, with the other inputs unchanged.")
                        put("maxLength", Cursor.MAX_CHARS)
                    }
                }
                put("additionalProperties", false)
            }
        }
    }
}
