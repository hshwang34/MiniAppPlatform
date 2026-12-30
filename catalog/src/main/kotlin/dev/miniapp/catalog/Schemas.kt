package dev.miniapp.catalog

import io.github.optimumcode.json.schema.FormatBehavior
import io.github.optimumcode.json.schema.JsonSchema
import io.github.optimumcode.json.schema.JsonSchemaLoader
import io.github.optimumcode.json.schema.SchemaOption
import io.github.optimumcode.json.schema.ValidationError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

internal val json = Json { explicitNulls = false }

/** A file that is packed with this module, from `schema/` at the repository root. */
internal fun resource(name: String): String? =
    Catalog::class.java.getResourceAsStream("/$name")?.use { it.readBytes().decodeToString() }

/** One JSON Schema, read once and used for many values. */
internal class Check(private val schema: JsonSchema) {
    /** Describes the first problem, or returns null when [value] fits. */
    fun firstProblem(value: JsonElement): String? {
        val errors = mutableListOf<ValidationError>()
        if (schema.validate(value, errors::add)) return null
        val error = errors.firstOrNull() ?: return "it does not match the expected format"
        val place = error.objectPath.toString()
        return if (place.isEmpty()) error.message else "$place: ${error.message}"
    }
}

/** Describes the first problem, or returns null when [value] fits [schema]. */
fun firstProblem(schema: JsonObject, value: JsonElement): String? = Schemas.of(schema).firstProblem(value)

/** Describes the first problem of a manifest, or returns null when its form is right. */
fun firstManifestProblem(manifest: JsonElement): String? = Schemas.manifest.firstProblem(manifest)

internal object Schemas {
    // Without this a day such as 2026-02-30 would pass.
    private val loader = JsonSchemaLoader.create()
        .withSchemaOption(SchemaOption.FORMAT_BEHAVIOR_OPTION, FormatBehavior.ANNOTATION_AND_ASSERTION)

    fun of(schema: JsonObject) = Check(loader.fromJsonElement(schema))

    val manifest by lazy {
        Check(
            JsonSchema.fromDefinition(
                checkNotNull(resource("manifest.schema.json")) { "manifest.schema.json is missing" },
            ),
        )
    }
    val catalog by lazy { of(read("catalog.schema.json")) }
    val standIn by lazy { of(read("stand-in.schema.json")) }

    /** The JSON Schema keywords a manifest may use, for an object. The catalog's own schemas keep to the same ones. */
    val allowedKeywords by lazy {
        val manifest = read("manifest.schema.json")
        of(
            buildJsonObject {
                put("\$schema", manifest.getValue("\$schema"))
                put("\$defs", manifest.getValue("\$defs"))
                put("\$ref", "#/\$defs/objectSchema")
            },
        )
    }

    private fun read(name: String) =
        json.parseToJsonElement(checkNotNull(resource(name)) { "$name is missing" }).jsonObject
}
