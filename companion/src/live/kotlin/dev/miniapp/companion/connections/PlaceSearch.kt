package dev.miniapp.companion.connections

import dev.miniapp.catalog.isOneLine
import java.math.RoundingMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl

/**
 * The place search of the `weather` block, asked of Open-Meteo's geocoding service. It sends the name that was typed
 * and nothing else of the app. What comes back is text that strangers wrote, so every text is held to one readable
 * line of a bounded length, and an answer with one that isn't is refused whole.
 */
internal object PlaceSearch {
    const val OPERATION = "find_place"

    private const val HOST = "geocoding-api.open-meteo.com"

    /** As many as the catalog's answer may hold. */
    private const val MOST = 5

    /** The longest name, region or country, as the catalog says it. Checked here too, so that this file can be read alone. */
    private const val LONGEST = 100

    /** About a kilometre, like a position that an app gives. A search must not hand back a more exact one. */
    private const val DECIMALS = 2

    fun address(values: JsonObject): HttpUrl {
        val name = (values["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(::isOneLine)
            ?: throw Refused("The name is not one line of text.")
        // The name becomes one value of the query, whatever signs it holds. It can't add a value or change the path.
        return HttpUrl.Builder().scheme("https").host(HOST).addPathSegments("v1/search")
            .addQueryParameter("name", name)
            .addQueryParameter("count", "$MOST")
            .addQueryParameter("language", "en")
            .addQueryParameter("format", "json")
            .build()
    }

    fun result(answer: JsonObject): JsonObject {
        // The service leaves the list out when it found nothing. That is an answer, not a failure.
        val found = when (val results = answer["results"]) {
            null -> emptyList()
            is JsonArray -> results
            else -> throw Refused("The places are not a list.")
        }
        if (found.size > MOST) throw Refused("The answer has more places than were asked for.")
        val places = found.map { entry ->
            val place = entry as? JsonObject ?: throw Refused("A place is not an object.")
            // The service sends much more about a place: its height, its people, its post codes. Only what the
            // catalog names is copied.
            buildJsonObject {
                put("name", text(place, "name") ?: throw Refused("A place has no name."))
                text(place, "admin1")?.let { put("region", it) }
                // The service leaves an empty field out. One such place must not fail the whole search.
                text(place, "country")?.let { put("country", it) }
                put("latitude", rounded(place, "latitude", 90))
                put("longitude", rounded(place, "longitude", 180))
            }
        }
        return buildJsonObject { put("places", JsonArray(places)) }
    }

    /** Null when the service left the text out or sent an empty one. Anything but one readable line is refused. */
    private fun text(place: JsonObject, name: String): String? {
        val value = place[name]
        if (value == null || value is JsonNull) return null
        val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw Refused("A text is not a text.")
        if (text.isEmpty()) return null
        if (text.codePointCount(0, text.length) > LONGEST || !isOneLine(text)) throw Refused(
            "A text is not one short line.",
        )
        return text
    }

    private fun rounded(place: JsonObject, name: String, most: Int): Double {
        val number = (place[name] as? JsonPrimitive)?.takeIf {
            !it.isString
        }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }
            ?: throw Refused("A position is not a number.")
        // Checked before rounding, so that a number far outside can't be rounded at great cost.
        if (number < -most || number > most) throw Refused("A position is not on the map.")
        // Adding zero turns the "-0.0" that a small negative number rounds to into a plain zero.
        return number.toBigDecimal().setScale(DECIMALS, RoundingMode.HALF_EVEN).toDouble() + 0.0
    }
}
