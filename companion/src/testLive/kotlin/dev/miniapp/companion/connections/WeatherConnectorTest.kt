package dev.miniapp.companion.connections

import dev.miniapp.catalog.Catalog
import java.time.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The saved answers are made up, in the shape that Open-Meteo documents. A live call by hand comes before a release. */
class WeatherConnectorTest {
    private val forecast = saved("forecast")
    private val pastDays = saved("past_days")
    private val week = values(days = 7)
    private val today = LocalDate.of(2026, 12, 25)

    private fun saved(name: String): JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/open-meteo/$name.json")!!.readText()).jsonObject

    private fun values(days: Int) = buildJsonObject {
        put("latitude", 52.52)
        put("longitude", 13.41)
        put("days", days)
    }

    /** [answer] with one of its daily fields changed, or taken out when [change] gives null. */
    private fun changed(answer: JsonObject, field: String, change: (JsonArray?) -> JsonElement?): JsonObject {
        val daily = answer.getValue("daily").jsonObject
        val value = change(daily[field] as JsonArray?)
        return JsonObject(
            answer + ("daily" to JsonObject(if (value == null) daily - field else daily + (field to value))),
        )
    }

    private fun at(place: Int, value: JsonElement): (JsonArray?) -> JsonElement =
        { list -> JsonArray(list!!.mapIndexed { index, old -> if (index == place) value else old }) }

    private fun refused(operation: String, answer: JsonObject, values: JsonObject = week) {
        assertThrows(Refused::class.java) { WeatherConnector.result(operation, values, answer) }
    }

    @Test
    fun `the forecast is asked of the one host, with the position, the days and nothing else of the app`() {
        val address = WeatherConnector.address("forecast", values(days = 3), today)
        assertEquals("https", address.scheme)
        assertEquals("api.open-meteo.com", address.host)
        assertTrue(address.host in Catalog.standard.block("weather")!!.hosts)
        assertEquals("/v1/forecast", address.encodedPath)
        assertEquals(
            setOf("latitude", "longitude", "timezone", "daily", "start_date", "end_date"),
            address.queryParameterNames,
        )
        assertEquals("52.52", address.queryParameter("latitude"))
        assertEquals("13.41", address.queryParameter("longitude"))
        // The phone's today comes first, also where it is already tomorrow.
        assertEquals("2026-12-25", address.queryParameter("start_date"))
        assertEquals("2026-12-27", address.queryParameter("end_date"))
        assertEquals("auto", address.queryParameter("timezone"))
        assertEquals(
            setOf(
                "weather_code",
                "temperature_2m_max",
                "temperature_2m_min",
                "precipitation_sum",
                "precipitation_probability_max",
                "wind_speed_10m_max",
                "sunrise",
                "sunset",
            ),
            address.queryParameter("daily")!!.split(",").toSet(),
        )
    }

    @Test
    fun `one day is only today, and days go on into the next year`() {
        val one = WeatherConnector.address("forecast", values(days = 1), today)
        assertEquals("2026-12-25", one.queryParameter("start_date"))
        assertEquals("2026-12-25", one.queryParameter("end_date"))
        val late = WeatherConnector.address("forecast", week, LocalDate.of(2026, 12, 30))
        assertEquals("2027-01-05", late.queryParameter("end_date"))
    }

    @Test
    fun `past days are asked with the phone's today as the last one`() {
        val address = WeatherConnector.address("past_days", values(days = 30), today)
        assertEquals("/v1/forecast", address.encodedPath)
        assertEquals(
            setOf("latitude", "longitude", "timezone", "daily", "start_date", "end_date"),
            address.queryParameterNames,
        )
        assertEquals("2026-11-25", address.queryParameter("start_date"))
        assertEquals("2026-12-25", address.queryParameter("end_date"))
        assertFalse("precipitation_probability_max" in address.queryParameter("daily")!!)
    }

    @Test
    fun `a position is written out in full and a value that is no number is refused`() {
        val small = buildJsonObject {
            put("latitude", -0.01)
            put("longitude", 1.0E-2)
            put("days", 1)
        }
        val address = WeatherConnector.address("forecast", small)
        assertEquals("-0.01", address.queryParameter("latitude"))
        assertEquals("0.01", address.queryParameter("longitude"))
        val words = buildJsonObject {
            put("latitude", "52.52&daily=everything")
            put("longitude", 13.41)
            put("days", 1)
        }
        assertThrows(Refused::class.java) { WeatherConnector.address("forecast", words) }
        assertThrows(Refused::class.java) {
            WeatherConnector.address("forecast", JsonObject(week + ("days" to JsonPrimitive("7"))))
        }
        assertThrows(Refused::class.java) { WeatherConnector.address("forecast", JsonObject(week - "days")) }
        assertThrows(Refused::class.java) { WeatherConnector.address("somewhere_else", week) }
    }

    @Test
    fun `the saved forecast becomes what the catalog names`() {
        val result = WeatherConnector.result("forecast", week, forecast)
        assertNull(Catalog.standard.operation("weather", "forecast")!!.problemWithAnswer(result))
        assertEquals(setOf("days"), result.keys)
        val days = result.getValue("days").jsonArray
        assertEquals(7, days.size)
        val expected = """
            {"day":"2026-06-10","sky":"partly_cloudy","high":23.4,"low":14.1,"rain":0.0,"rainChance":10,"wind":14.8,
            "sunrise":"2026-06-10T04:44:00+02:00","sunset":"2026-06-10T21:28:00+02:00"}
        """
        assertEquals(Json.parseToJsonElement(expected), days[0])
        assertEquals(
            listOf("partly_cloudy", "rain", "showers", "clear", "clear", "thunder", "cloudy"),
            days.map { (it.jsonObject.getValue("sky") as JsonPrimitive).content },
        )
    }

    @Test
    fun `the saved past days become what the catalog names, without today`() {
        val result = WeatherConnector.result("past_days", week, pastDays)
        assertNull(Catalog.standard.operation("weather", "past_days")!!.problemWithAnswer(result))
        val days = result.getValue("days").jsonArray
        assertEquals(7, days.size)
        val expected = """
            {"day":"2026-06-09","sky":"cloudy","high":21.9,"low":15.0,"rain":0.3,"wind":16.1,
            "sunrise":"2026-06-09T04:43:00+02:00","sunset":"2026-06-09T21:32:00+02:00"}
        """
        assertEquals(Json.parseToJsonElement(expected), days[6])
        assertEquals("2026-06-03", (days[0].jsonObject.getValue("day") as JsonPrimitive).content)
    }

    @Test
    fun `nothing but the catalog's fields is handed on`() {
        val text = WeatherConnector.result("forecast", week, forecast).toString()
        // The position of the service's grid cell, its height and the time zone say more than was asked.
        val extra = listOf(
            "13.419998", "latitude", "longitude", "elevation", "38.0", "Berlin", "timezone", "units",
            "generationtime",
        )
        for (kept in extra) {
            assertFalse(kept, kept in text)
        }
    }

    @Test
    fun `a field that was not asked for fails the whole answer`() {
        refused("forecast", changed(forecast, "uv_index_max") { JsonArray(List(7) { JsonPrimitive(5.5) }) })
        // The chance of rain belongs to the forecast only.
        refused(
            "past_days",
            changed(pastDays, "precipitation_probability_max") { JsonArray(List(8) { JsonPrimitive(10) }) },
        )
    }

    @Test
    fun `a missing field that every day needs fails the whole answer`() {
        for (field in listOf(
            "time",
            "weather_code",
            "temperature_2m_max",
            "temperature_2m_min",
            "precipitation_sum",
            "precipitation_probability_max",
        )) {
            refused("forecast", changed(forecast, field) { null })
        }
        refused("forecast", JsonObject(forecast - "daily"))
        refused("forecast", JsonObject(forecast + ("daily" to JsonArray(emptyList()))))
        for (place in 0..6) refused("forecast", changed(forecast, "temperature_2m_max", at(place, JsonNull)))
        refused("forecast", changed(forecast, "weather_code", at(3, JsonNull)))
        refused("forecast", changed(forecast, "time", at(0, JsonNull)))
    }

    @Test
    fun `a field of the wrong kind fails the whole answer`() {
        refused("forecast", changed(forecast, "weather_code", at(2, JsonPrimitive("3"))))
        refused("forecast", changed(forecast, "weather_code", at(2, JsonPrimitive(3.5))))
        refused("forecast", changed(forecast, "temperature_2m_max", at(2, JsonPrimitive("warm"))))
        refused("forecast", changed(forecast, "temperature_2m_max", at(2, JsonPrimitive(true))))
        refused("forecast", changed(forecast, "precipitation_probability_max", at(2, JsonPrimitive(12.5))))
        refused("forecast", changed(forecast, "time", at(2, JsonPrimitive(20260612))))
        refused("forecast", changed(forecast, "sunrise", at(2, JsonPrimitive("early"))))
        refused("forecast", changed(forecast, "sunset", at(2, JsonPrimitive(2128))))
        refused("forecast", changed(forecast, "precipitation_sum") { JsonPrimitive(1.5) })
        refused("forecast", changed(forecast, "wind_speed_10m_max") { JsonObject(emptyMap()) })
    }

    @Test
    fun `a sky that is not known here fails the whole answer`() {
        for (code in listOf(4, 42, 100, -1)) refused(
            "forecast",
            changed(forecast, "weather_code", at(5, JsonPrimitive(code))),
        )
    }

    @Test
    fun `other days than were asked for fail the whole answer`() {
        refused("forecast", forecast, values(days = 6))
        refused("forecast", forecast, values(days = 3))
        refused("forecast", changed(forecast, "sunset") { JsonArray(it!!.drop(1)) })
        // Past days come with today. The saved answer has eight, for seven days back.
        refused("past_days", pastDays, values(days = 8))
        refused("past_days", forecast)
    }

    @Test
    fun `what a day may be without is left out, as the service does`() {
        val calm = WeatherConnector.result("forecast", week, changed(forecast, "wind_speed_10m_max", at(1, JsonNull)))
        assertFalse("wind" in calm.getValue("days").jsonArray[1].jsonObject)
        assertTrue("wind" in calm.getValue("days").jsonArray[0].jsonObject)
        val noWind = WeatherConnector.result("forecast", week, changed(forecast, "wind_speed_10m_max") { null })
        assertNull(Catalog.standard.operation("weather", "forecast")!!.problemWithAnswer(noWind))
        assertTrue(noWind.getValue("days").jsonArray.none { "wind" in it.jsonObject })
    }

    @Test
    fun `where the sun stays up or down, the day has no sunrise and no sunset`() {
        val polar = listOf(
            changed(changed(forecast, "sunrise", at(0, JsonNull)), "sunset", at(0, JsonNull)),
            changed(changed(forecast, "sunrise") { null }, "sunset") { null },
            // Both at the same moment, or on a day that is not this one.
            changed(
                changed(forecast, "sunrise", at(0, JsonPrimitive("2026-06-10T00:00"))),
                "sunset",
                at(0, JsonPrimitive("2026-06-10T00:00")),
            ),
            changed(
                changed(forecast, "sunrise", at(0, JsonPrimitive("1970-01-01T00:00"))),
                "sunset",
                at(0, JsonPrimitive("2026-06-11T00:30")),
            ),
        )
        for (answer in polar) {
            val result = WeatherConnector.result("forecast", week, answer)
            assertNull(Catalog.standard.operation("weather", "forecast")!!.problemWithAnswer(result))
            val day = result.getValue("days").jsonArray[0].jsonObject
            assertFalse("sunrise" in day)
            assertFalse("sunset" in day)
        }
    }

    @Test
    fun `times are those of the place, also after its clocks change`() {
        val spring = buildJsonObject {
            put("timezone", "Europe/Berlin")
            put("utc_offset_seconds", 3600)
            put(
                "daily",
                Json.parseToJsonElement(
                    """
                {"time":["2026-03-28","2026-03-29"],"weather_code":[0,0],"temperature_2m_max":[9.0,10.0],"temperature_2m_min":[1.0,2.0],
                "precipitation_sum":[0.0,0.0],"precipitation_probability_max":[0,0],"wind_speed_10m_max":[5.0,5.0],
                "sunrise":["2026-03-28T05:52","2026-03-29T06:50"],"sunset":["2026-03-28T18:30","2026-03-29T19:32"]}
                """,
                ),
            )
        }
        val days = WeatherConnector.result("forecast", values(days = 2), spring).getValue("days").jsonArray
        assertEquals(JsonPrimitive("2026-03-28T05:52:00+01:00"), days[0].jsonObject["sunrise"])
        assertEquals(JsonPrimitive("2026-03-29T06:50:00+02:00"), days[1].jsonObject["sunrise"])
        // A name that this computer doesn't know leaves the distance from UTC that the service gave.
        val unnamed =
            WeatherConnector.result(
                "forecast",
                values(days = 2),
                JsonObject(spring + ("timezone" to JsonPrimitive("Mars/Olympus"))),
            )
        assertEquals(
            JsonPrimitive("2026-03-29T06:50:00+01:00"),
            unnamed.getValue("days").jsonArray[1].jsonObject["sunrise"],
        )
        refused("forecast", JsonObject(spring - "timezone" - "utc_offset_seconds"), values(days = 2))
    }
}
