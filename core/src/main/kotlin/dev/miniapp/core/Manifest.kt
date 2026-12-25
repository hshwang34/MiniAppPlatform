package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import io.github.optimumcode.json.schema.FormatBehavior
import io.github.optimumcode.json.schema.JsonSchema
import io.github.optimumcode.json.schema.JsonSchemaLoader
import io.github.optimumcode.json.schema.SchemaOption
import io.github.optimumcode.json.schema.ValidationError
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

@Serializable
data class Manifest(
    val formatVersion: Int,
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val access: List<AccessRequest>,
    val dataTypes: List<DataType>,
    val tools: List<Tool>,
    /** What the app is for, in one sentence. Only for the search. */
    val about: String? = null,
) {
    internal val basicTools: List<BasicTool> by lazy { BasicTool.of(this) }

    /** Everything the assistant can call: the platform's tools for this app's data, then the app's own. */
    val offeredTools: List<Tool> get() = basicTools.map { it.tool } + tools

    /**
     * The same tools as an MCP tool list, for the assistant. Each one starts with who provides it, in the
     * platform's words and before any text from the app.
     */
    fun toolList(): JsonArray = JsonArray(
        offeredTools.map { tool ->
            val platform = tool.provider == ToolProvider.PLATFORM
            val shape = json.encodeToJsonElement(tool.copy(description = describe(tool), search = null)) as JsonObject
            val meta = buildJsonObject { put(PROVIDER, if (platform) "platform" else "app") }
            JsonObject(shape + ("_meta" to meta))
        },
    )

    /** The description for an assistant. It starts with who wrote it, because an app can write anything. */
    fun describe(tool: Tool): String =
        if (tool.provider == ToolProvider.PLATFORM) "Basic tool from the platform. ${tool.description} Field names and allowed values come from the mini-app."
        else "The mini-app's own tool. ${tool.description}"

    fun tool(name: String): Tool? = offeredTools.find { it.name == name }

    fun dataType(name: String): DataType? = dataTypes.find { it.name == name }

    /** What the app asks of one block of the catalog, or null when it didn't declare it. */
    fun block(name: String): AccessRequest? = access.find { it.capability == BLOCK && it.name == name }

    /** The web addresses of its own that the app may read below. Empty for most apps. */
    val webAddresses: List<String> get() = access.find { it.capability == WEB }?.addresses.orEmpty()

    /** True when the app declares a block that reads something about the person, such as health. */
    fun isPrivate(catalog: Catalog = Catalog.standard): Boolean =
        access.any { it.capability == BLOCK && catalog.block(it.name.orEmpty())?.isPrivate == true }

    /** True when the app can get text that someone outside wrote: from an operation that returns text, or from its own address. */
    fun holdsOutsideText(catalog: Catalog = Catalog.standard): Boolean = webAddresses.isNotEmpty() ||
        access.any { asked -> asked.capability == BLOCK && asked.operations.any { catalog.operation(asked.name.orEmpty(), it)?.text == true } }

    /** The search words that the app wrote for one of its [offeredTools]. */
    fun searchWords(tool: Tool): SearchWords {
        if (tool.provider == ToolProvider.APP) return tool.search ?: SearchWords()
        val basic = basicTools.find { it.tool.name == tool.name } ?: return SearchWords()
        return basic.type.search[basic.action] ?: SearchWords()
    }

    /**
     * Whether a tool can delete something that was saved. An app's own tool that changes something always can, whatever
     * the app says about it: nothing stops it from staging a deletion.
     */
    fun canDelete(tool: Tool): Boolean =
        if (tool.provider == ToolProvider.APP) !tool.readOnly
        else basicTools.any { it.action == BasicAction.DELETE && it.tool.name == tool.name }

    /**
     * True when nothing the person agreed to has changed. The name and the search words count too. They give an app no
     * new right, but with others it can be found for requests that were meant for another app.
     */
    internal fun asksForSameAs(other: Manifest) =
        name == other.name && asked() == other.asked() && dataTypes == other.dataTypes && tools == other.tools && about == other.about

    /** What it asks to use, whatever the order in which it is written. */
    private fun asked(): Set<AccessRequest> =
        access.map { it.copy(operations = it.operations.sorted(), addresses = it.addresses.sorted()) }.toSet()

    private fun everySearchText(): List<String> = listOfNotNull(about) + dataTypes.flatMap { it.alsoCalled } +
        (dataTypes.flatMap { it.search.values } + tools.mapNotNull { it.search }).flatMap { listOfNotNull(it.whenToUse) + it.tags + it.asks }

    companion object {
        const val RECORDS = "records"
        const val BLOCK = "block"
        const val WEB = "web"
        const val PROVIDER = "dev.miniapp/provider"
        private const val MAX_CHARS = 256 * 1024

        private val format: JsonSchema by lazy {
            val stream = checkNotNull(Manifest::class.java.getResourceAsStream("/manifest.schema.json"))
            JsonSchema.fromDefinition(stream.use { it.readBytes().decodeToString() })
        }

        /**
         * @param catalog the blocks this platform knows. An app that names another one is refused, and so is one with
         * an address of its own while the catalog has those switched off.
         */
        fun parse(text: String, catalog: Catalog = Catalog.standard): Manifest {
            val element = SafeJson.parseObject(text, MAX_CHARS) ?: invalid("it is not readable JSON")
            firstProblem(format, element)?.let { invalid(it) }
            val manifest = json.decodeFromJsonElement<Manifest>(element)
            if (manifest.tools.distinctBy { it.name }.size != manifest.tools.size) {
                invalid("two tools have the same name")
            }
            if (manifest.dataTypes.distinctBy { it.name }.size != manifest.dataTypes.size) {
                invalid("two data types have the same name")
            }
            if (looksTwice(manifest.tools.map { it.label })) invalid("two tools have the same title")
            if (looksTwice(manifest.dataTypes.map { it.title })) invalid("two data types have the same title")
            manifest.dataTypes.forEach(::checkUnique)
            // Format 1 has only the one shape, and what it says there was never checked further. It stays that way,
            // so that an app that is installed stays valid.
            if (manifest.formatVersion > 1) checkAccess(manifest.access, catalog)
            // A line break is an invisible character too.
            if (manifest.everySearchText().any { it.isBlank() || visibleText(it) != it }) {
                invalid("its search words have an empty text, a line break or an invisible character")
            }
            return manifest
        }

        /**
         * The data types of an app that is installed, for showing and undoing what it saved. After an update of the
         * platform with stricter rules its description may not be valid any more, and its changes must not get stuck. So
         * whatever can still be read counts, and without anything the list is empty.
         */
        internal fun savedTypes(text: String): List<DataType> = try {
            parse(text).dataTypes
        } catch (_: Exception) {
            val types = SafeJson.parseObject(text, text.length)?.get("dataTypes") as? JsonArray
            types.orEmpty().mapNotNull { savedType(it as? JsonObject ?: return@mapNotNull null) }
        }

        private fun savedType(type: JsonObject): DataType? {
            val name = type["name"].textOrNull() ?: return null
            val properties = ((type["schema"] as? JsonObject)?.get("properties") as? JsonObject).orEmpty()
            return DataType(
                name, title = visibleText(type["title"].textOrNull() ?: name),
                schema = JsonObject(mapOf("properties" to JsonObject(properties.filterValues { it is JsonObject }))),
                unique = (type["unique"] as? JsonArray).orEmpty().mapNotNull { it.textOrNull() }.toSet(),
            )
        }

        private fun checkAccess(access: List<AccessRequest>, catalog: Catalog) {
            for (once in listOf(RECORDS, WEB)) {
                if (access.count { it.capability == once } > 1) invalid("it asks for $once twice")
            }
            val blocks = access.filter { it.capability == BLOCK }
            if (blocks.distinctBy { it.name }.size != blocks.size) invalid("it asks for the same block twice")
            // The question shows the reason. A line break is an invisible character too.
            if (access.any { it.reason.isBlank() || visibleText(it.reason) != it.reason }) {
                invalid("a reason is empty or has a line break or an invisible character")
            }
            for (asked in blocks) {
                val name = asked.name.orEmpty()
                val block = catalog.block(name) ?: tooNew(name)
                asked.operations.find { block.operation(it) == null }?.let { tooNew("$name.$it") }
                val longest = block.maxDays
                if (asked.days != null && longest == null) invalid("$name has no period, so it can't have days")
                if (asked.days != null && longest != null && asked.days > longest) invalid("$name allows $longest days at most")
            }
            // Switched off in the catalog until it is finished and tested. It is refused like a block that isn't there.
            if (!catalog.ownAddresses && access.any { it.capability == WEB }) tooNew(WEB)
            for (web in access.filter { it.capability == WEB }) {
                web.addresses.forEach { address -> webAddressProblem(address)?.let { invalid("the address $address $it") } }
            }
        }

        /** A newer builder made this app for a block that came later. The name fits the schema, so it is safe to show. */
        private fun tooNew(name: String): Nothing = refuse(
            RefusalCode.PACKAGE_BAD_MANIFEST,
            "This app needs a newer version of MiniApps. It uses \"$name\", which this version doesn't know.",
        )

        private fun checkUnique(type: DataType) {
            for (name in type.unique) {
                val field = type.properties[name]
                if (field?.get("type").textOrNull() != "string" || name !in type.required) {
                    invalid("${type.title} can only be unique by required text fields")
                }
                // The same moment can be written in several ways.
                if (field?.get("format").textOrNull() == "date-time") invalid("${type.title} can't be unique by a time")
            }
        }

        private fun invalid(reason: String): Nothing = refuse(
            RefusalCode.PACKAGE_BAD_MANIFEST,
            "This package's description or tool list is not valid: $reason.",
        )
    }
}

/**
 * One thing an app asks to use. [capability] says which of three it is, and so which of the other fields count.
 *
 * @property reason the app's own words for the person.
 * @property name for a block: its name in the catalog.
 * @property operations for a block: the operations the app uses. For health, the types the person can tick.
 * @property days for a block that reads days back: how many days before the person's yes. Null means the longest the block allows.
 * @property addresses for [Manifest.WEB]: the addresses the person is asked about. The app reads only below them.
 */
@Serializable
data class AccessRequest(
    val capability: String,
    val reason: String,
    val name: String? = null,
    val operations: List<String> = emptyList(),
    val days: Int? = null,
    val addresses: List<String> = emptyList(),
)

@Serializable
data class DataType(
    val name: String,
    val title: String,
    val schema: JsonObject,
    /**
     * What the platform may offer for this data without running the app. An app with its own tool for one
     * of these actions should leave that action out, so that the assistant sees only one way to do it.
     */
    val basicTools: Set<BasicAction> = BasicAction.entries.toSet(),
    /** Fields whose values, taken together, only one item may have. */
    val unique: Set<String> = emptySet(),
    /** Other words for the item. Only for the search. */
    val alsoCalled: List<String> = emptyList(),
    /** Search words for the platform's tools for this data. */
    val search: Map<BasicAction, SearchWords> = emptyMap(),
) {
    internal val properties: Map<String, JsonObject>
        get() = (schema["properties"] as? JsonObject).orEmpty().mapValues { it.value as JsonObject }

    internal val required: Set<String>
        get() = (schema["required"] as? JsonArray).orEmpty().mapNotNull { it.textOrNull() }.toSet()
}

/** How a person would ask for a tool. Only the search reads this. It is never shown to the model. */
@Serializable
data class SearchWords(
    /** The situation that the tool is for, in one sentence. */
    @SerialName("when") val whenToUse: String? = null,
    val tags: List<String> = emptyList(),
    /** Whole requests, as a person would say them. */
    val asks: List<String> = emptyList(),
)

enum class ToolProvider { PLATFORM, APP }

/** Follows the MCP tool shape. */
@Serializable
data class Tool(
    val name: String,
    val title: String? = null,
    val description: String,
    val inputSchema: JsonObject,
    val annotations: ToolAnnotations,
    /** Set by the platform. A package can't claim it. */
    @Transient val provider: ToolProvider = ToolProvider.APP,
    val search: SearchWords? = null,
) {
    val label: String get() = title ?: annotations.title ?: name
    val readOnly: Boolean get() = annotations.readOnly
}

@Serializable
data class ToolAnnotations(
    val title: String? = null,
    @SerialName("readOnlyHint") val readOnly: Boolean,
    @SerialName("destructiveHint") val destructive: Boolean? = null,
    @SerialName("idempotentHint") val idempotent: Boolean? = null,
    @SerialName("openWorldHint") val openWorld: Boolean? = null,
)

/** Returns a description of the first problem, or null when [value] fits [schema]. */
internal fun firstProblem(schema: JsonObject, value: JsonElement): String? =
    firstProblem(checkingFormats.fromJsonElement(schema), value)

private val checkingFormats = JsonSchemaLoader.create()
    .withSchemaOption(SchemaOption.FORMAT_BEHAVIOR_OPTION, FormatBehavior.ANNOTATION_AND_ASSERTION)

private fun firstProblem(schema: JsonSchema, value: JsonElement): String? {
    val errors = mutableListOf<ValidationError>()
    if (schema.validate(value, errors::add)) return null
    val error = errors.firstOrNull() ?: return "it does not match the expected format"
    val place = error.objectPath.toString()
    return if (place.isEmpty()) error.message else "$place: ${error.message}"
}
