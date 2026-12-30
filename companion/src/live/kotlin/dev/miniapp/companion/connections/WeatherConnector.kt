package dev.miniapp.companion.connections

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl

/**
 * The `weather` block, asked of Open-Meteo. It sends a position that is already rounded, and a number of days. The
 * place search is another service of theirs, and [PlaceSearch] knows it.
 */
internal object WeatherConnector : Connector {
    override val block = "weather"

    private const val HOST = "api.open-meteo.com"
    private const val FORECAST = "forecast"
    private const val PAST_DAYS = "past_days"

    // Open-Meteo's names for one value a day.
    private const val DAY = "time"
    private const val SKY = "weather_code"
    private const val HIGH = "temperature_2m_max"
    private const val LOW = "temperature_2m_min"
    private const val RAIN = "precipitation_sum"
    private const val RAIN_CHANCE = "precipitation_probability_max"
    private const val WIND = "wind_speed_10m_max"
    private const val SUNRISE = "sunrise"
    private const val SUNSET = "sunset"
    private val past = listOf(SKY, HIGH, LOW, RAIN, WIND, SUNRISE, SUNSET)
    private val coming = past + RAIN_CHANCE

    /** What the catalog allows a day to be without. The service leaves out a field that it has nothing for. */
    private val optional = setOf(WIND, SUNRISE, SUNSET)

    private val withOffset = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx")

    override fun address(operation: String, values: JsonObject): HttpUrl = address(operation, values, LocalDate.now())

    /**
     * [today] is the phone's date, because an app looks for its own today in the answer. Counted from the place's
     * date, the days would leave out today wherever the date has already changed.
     */
    fun address(operation: String, values: JsonObject, today: LocalDate): HttpUrl {
        if (operation == PlaceSearch.OPERATION) return PlaceSearch.address(values)
        val days = whole(values[DAYS]) ?: throw Refused("The days are not a whole number.")
        val address = HttpUrl.Builder().scheme("https").host(HOST).addPathSegments("v1/forecast")
            .addQueryParameter("latitude", position(values, "latitude"))
            .addQueryParameter("longitude", position(values, "longitude"))
            // Each day and its times are on the clock of that place.
            .addQueryParameter("timezone", "auto")
        when (operation) {
            FORECAST -> address.addQueryParameter("daily", coming.joinToString(","))
                .addQueryParameter("start_date", "$today").addQueryParameter("end_date", "${today.plusDays(days - 1L)}")
            // Today is asked for too, and left out of the result.
            PAST_DAYS -> address.addQueryParameter("daily", past.joinToString(","))
                .addQueryParameter("start_date", "${today.minusDays(days.toLong())}").addQueryParameter(
                    "end_date",
                    "$today",
                )
            else -> throw Refused("Not an operation of this block.")
        }
        return address.build()
    }

    override fun result(operation: String, values: JsonObject, answer: JsonObject): JsonObject {
        if (operation == PlaceSearch.OPERATION) return PlaceSearch.result(answer)
        val asked = whole(values[DAYS]) ?: throw Refused("The days are not a whole number.")
        val (names, sent) = when (operation) {
            FORECAST -> coming to asked
            PAST_DAYS -> past to asked + 1
            else -> throw Refused("Not an operation of this block.")
        }
        val daily = answer["daily"] as? JsonObject ?: throw Refused("The answer has no days.")
        // A field that was not asked for, or a missing one that every day needs, means that the service changed.
        // Guessing would hide that.
        val wanted = names.toSet() + DAY
        if (!wanted.containsAll(daily.keys) || !daily.keys.containsAll(wanted - optional)) {
            throw Refused("The answer has other fields than were asked for.")
        }
        val columns = daily.mapValues { it.value as? JsonArray ?: throw Refused("A field is not a list.") }
        if (columns.values.any { it.size != sent }) throw Refused("The answer has other days than were asked for.")
        val zone = zone(answer)
        val days = List(asked) { at ->
            buildJsonObject {
                val day = text(columns, DAY, at) ?: throw Refused("A day has no date.")
                put("day", day)
                put("sky", sky(whole(columns.getValue(SKY)[at]) ?: throw Refused("A day has no sky.")))
                put("high", number(columns, HIGH, at) ?: throw Refused("A day has no warmest."))
                put("low", number(columns, LOW, at) ?: throw Refused("A day has no coldest."))
                put("rain", number(columns, RAIN, at) ?: throw Refused("A day has no rain."))
                if (operation == FORECAST) {
                    put(
                        "rainChance",
                        whole(columns.getValue(RAIN_CHANCE)[at]) ?: throw Refused("A day has no chance of rain."),
                    )
                }
                number(columns, WIND, at)?.let { put("wind", it) }
                val sunrise = text(columns, SUNRISE, at)
                val sunset = text(columns, SUNSET, at)
                // Where the sun stays up or down all day, the service has no time or one that means nothing.
                if (sunrise != sunset) {
                    sunrise?.let { moment(it, day, zone) }?.let { put("sunrise", it) }
                    sunset?.let { moment(it, day, zone) }?.let { put("sunset", it) }
                }
            }
        }
        return buildJsonObject { put("days", JsonArray(days)) }
    }

    private const val DAYS = "days"

    /** Written out in full, never as `1.0E-2`. The catalog's check already rounded it. */
    private fun position(values: JsonObject, name: String): String =
        (values[name] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBigDecimalOrNull()?.toPlainString()
            ?: throw Refused("The position is not a number.")

    /** Null when the service left the value out. A text or a truth value in its place is a different answer. */
    private fun number(columns: Map<String, JsonArray>, name: String, at: Int): JsonPrimitive? {
        val value = columns[name]?.get(at)
        if (value == null || value is JsonNull) return null
        return (value as? JsonPrimitive)?.takeIf { !it.isString && it.content.toBigDecimalOrNull() != null }
            ?: throw Refused("A value is not a number.")
    }

    private fun whole(value: JsonElement?): Int? {
        if (value == null || value is JsonNull) return null
        val number = (value as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBigDecimalOrNull()
        val whole = try {
            number?.intValueExact()
        } catch (_: ArithmeticException) {
            null
        }
        return whole ?: throw Refused("A value is not a whole number.")
    }

    private fun text(columns: Map<String, JsonArray>, name: String, at: Int): String? {
        val value = columns[name]?.get(at)
        if (value == null || value is JsonNull) return null
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw Refused("A value is not a text.")
    }

    /** Open-Meteo gives the time on the clock of that place, without saying how far that is from UTC. */
    private fun moment(local: String, day: String, zone: ZoneId): String? {
        val time = try {
            LocalDateTime.parse(local)
        } catch (_: DateTimeException) {
            throw Refused("A time can't be read.")
        }
        // A time on another day is not this day's sunrise.
        if (time.toLocalDate().toString() != day) return null
        return withOffset.format(time.atZone(zone))
    }

    /** The place's time zone by name, so that a day after the clocks change is right too. */
    private fun zone(answer: JsonObject): ZoneId {
        val name = (answer["timezone"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val seconds = (answer["utc_offset_seconds"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
        return name?.let(::named) ?: seconds?.let(::ahead)
            ?: throw Refused("The answer doesn't say which time zone its times are in.")
    }

    /** Null for a name that this phone doesn't know. */
    private fun named(zone: String): ZoneId? = try {
        ZoneId.of(zone)
    } catch (_: DateTimeException) {
        null
    }

    private fun ahead(seconds: Int): ZoneId? = try {
        ZoneOffset.ofTotalSeconds(seconds)
    } catch (_: DateTimeException) {
        null
    }

    /** The numbers are the weather codes of the World Meteorological Organization, as Open-Meteo documents them. */
    private fun sky(code: Int): String = when (code) {
        0, 1 -> "clear"
        2 -> "partly_cloudy"
        3 -> "cloudy"
        45, 48 -> "fog"
        51, 53, 55, 56, 57 -> "drizzle"
        61, 63, 65, 66, 67 -> "rain"
        71, 73, 75, 77, 85, 86 -> "snow"
        80, 81, 82 -> "showers"
        95, 96, 99 -> "thunder"
        else -> throw Refused("The sky has a code that is not known here.")
    }
}
