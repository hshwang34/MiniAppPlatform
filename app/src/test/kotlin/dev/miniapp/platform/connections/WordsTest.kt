package dev.miniapp.platform.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.LoggedRequest
import dev.miniapp.core.Manifest
import dev.miniapp.core.Outcome
import dev.miniapp.core.Question
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The platform's sentences about what an app can reach and read. They carry much of the safety, so each is pinned. */
class WordsTest {
    private val catalog = Catalog.standard
    private val weather = catalog.block("weather")!!
    private val health = catalog.block("health")!!

    private fun manifest(vararg access: String) = Manifest.parse(manifestText(*access))
    private fun app(name: String) = InstalledApp("a", "dev.miniapp.notes", name, "1.0", 1, "r1", "s", "{}", 0)

    // The sentence about the internet

    @Test
    fun `an app without a service or an address can't use the internet`() {
        for (access in listOf(arrayOf(RECORDS), arrayOf(RECORDS, HEALTH), emptyArray<String>())) {
            for (approved in listOf(false, true)) assertEquals(
                listOf("It can't use the internet, your files or other mini-apps."),
                reachLines(manifest(*access), catalog, approved),
            )
        }
    }

    @Test
    fun `an app with a service or an address is never said to be without the internet, and what it reaches is named`() {
        val each = listOf(arrayOf(WEATHER), arrayOf(WEB), arrayOf(WEATHER, WEB), arrayOf(RECORDS, HEALTH, WEATHER, WEB))
        for (access in each) for (approved in listOf(false, true)) {
            val lines = reachLines(manifest(*access), catalog, approved).joinToString(" ")
            assertFalse(lines, "can't use the internet" in lines)
            if (WEATHER in access) assertTrue(lines, "Weather (Open-Meteo)" in lines)
            // An own address in full, with its path.
            if (WEB in access) assertTrue(lines, ADDRESS in lines)
        }
    }

    @Test
    fun `the sentences are the brief's`() {
        val nothingElse = "It can't reach anything else on the internet, your files or other mini-apps."
        assertEquals(listOf("It can reach only Weather (Open-Meteo). $nothingElse"), reachLines(manifest(WEATHER), catalog, false))
        assertEquals(
            listOf("It can reach only Weather (Open-Meteo). $nothingElse", "It can also reach $ADDRESS, which you approved."),
            reachLines(manifest(WEATHER, WEB), catalog, addressApproved = true),
        )
        assertEquals(listOf("It can reach only $ADDRESS, which you approved. $nothingElse"), reachLines(manifest(WEB), catalog, true))
    }

    @Test
    fun `an address that was not approved is not said to be reachable`() {
        for (access in listOf(arrayOf(WEB), arrayOf(WEATHER, WEB))) {
            val lines = reachLines(manifest(*access), catalog, addressApproved = false).joinToString(" ")
            assertTrue(lines, "can't until you allow it" in lines)
            assertFalse(lines, "which you approved" in lines)
        }
    }

    @Test
    fun `what an app asks to use is listed with the developer's reason as the developer's`() {
        assertEquals(
            listOf(
                "Its own saved data. The developer says: Keeps your notes.",
                "Your health data: steps and sleep, the last 30 days, if you allow it. The developer says: Shows your steps.",
                "Weather (Open-Meteo). The developer says: Shows the weather.",
                "$ADDRESS, if you allow it. The developer says: Loads the fixtures.",
            ),
            usesLines(manifest(RECORDS, HEALTH, WEATHER, WEB), catalog),
        )
    }

    // The questions

    @Test
    fun `a listed service`() {
        val asked = Question.UseBlock(app("Run planner"), weather, listOf(weather.operation("forecast")!!), "Shows the weather.", null, emptyList(), false)
        val words = words(asked, catalog)
        assertEquals("Let Run planner use Weather?", words.title)
        assertEquals(listOf(weather.operation("forecast")!!.says, "Open-Meteo also sees your internet address."), words.lines)
        assertEquals("Allow" to "Not now", words.yes to words.no)
        // The catalog's sentence says what leaves. Nothing the app wrote is in this question.
        assertNull(words.reason)
        assertTrue(words.ticks.isEmpty() && !words.noIsMain)
    }

    private fun healthQuestion(vararg types: String, alsoUses: Boolean = false, ownAddress: Boolean = false) = words(
        Question.UseBlock(
            app("Sleep and weather"), health, types.map { health.operation(it)!! }, "To compare your nights.", 30,
            if (alsoUses) listOf(weather) else emptyList(), ownAddress,
        ),
        catalog,
    )

    @Test
    fun `health, with a box for each type`() {
        val words = healthQuestion("sleep", "heart_rate")
        assertEquals("Let Sleep and weather read your health data?", words.title)
        assertEquals(listOf(Tick("sleep", "Sleep"), Tick("heart_rate", "Heart rate")), words.ticks)
        assertEquals(
            listOf(
                "It gets a summary for each day: the last 30 days, and new days when you open the app.",
                "This app has no way to send it anywhere.",
            ),
            words.lines,
        )
        assertEquals("To compare your nights.", words.reason)
        assertEquals("Allow" to "Not now", words.yes to words.no)
    }

    @Test
    fun `one health type has no boxes and says what is read`() {
        val words = healthQuestion("sleep")
        assertTrue(words.ticks.isEmpty())
        assertEquals(health.operation("sleep")!!.says, words.lines.first())
    }

    @Test
    fun `where it can go`() {
        assertEquals(
            "This app also uses Weather (Open-Meteo). What it reads can be sent there.",
            healthQuestion("sleep", "steps", alsoUses = true).lines.last(),
        )
        // With an own address the question about sending follows, so no such line here.
        val lines = healthQuestion("sleep", "steps", alsoUses = true, ownAddress = true).lines
        assertEquals(listOf("It gets a summary for each day: the last 30 days, and new days when you open the app."), lines)
    }

    @Test
    fun `an own address, in stronger words when someone else chose it`() {
        val mine = words(Question.UseAddress(app("Club board"), listOf(ADDRESS), "Loads the fixtures.", chosenBySomeoneElse = false), catalog)
        assertEquals("Let Club board connect to this address?", mine.title)
        assertEquals(listOf(ADDRESS), mine.addresses)
        assertEquals(
            listOf("Anything you save in this app can be sent there. We don't know who runs it or what they do with it."),
            mine.lines,
        )
        assertEquals("Connect" to "Not now", mine.yes to mine.no)
        val theirs = words(Question.UseAddress(app("Club board"), listOf(ADDRESS), "Loads the fixtures.", chosenBySomeoneElse = true), catalog)
        assertEquals("Someone else chose this address.", theirs.lines.last())
        assertEquals(2, theirs.lines.size)
    }

    @Test
    fun `sending private data, where keeping apart is the main button`() {
        val asked = Question.SendPrivate(app("Club runs"), listOf(ADDRESS), setOf("health.sleep", "health.steps"), readsNow = true)
        val words = words(asked, catalog)
        assertEquals("Let Club runs send your health data to this address?", words.title)
        assertEquals(listOf(ADDRESS), words.addresses)
        assertEquals(
            listOf(
                "This app can read your sleep and your steps. It may have saved copies, and those can be sent too.",
                "We don't know who runs this address. What was sent can't be taken back.",
            ),
            words.lines,
        )
        assertEquals("Allow sending" to "Keep them apart", words.yes to words.no)
        assertTrue(words.noIsMain)
    }

    @Test
    fun `sending what was read before access went off, and what is new since an earlier yes`() {
        val before = words(Question.SendPrivate(app("Club runs"), listOf(ADDRESS), setOf("health.sleep"), readsNow = false), catalog)
        assertEquals("This app has read your sleep before and may have saved copies.", before.lines.first())
        val more = words(
            Question.SendPrivate(app("Club runs"), listOf(ADDRESS), setOf("health.sleep", "health.steps"), readsNow = true, covered = setOf("health.sleep")),
            catalog,
        )
        assertEquals("You allowed sending before. New since then: your steps.", more.lines[1])
    }

    @Test
    fun `an app's name can't bring its own lines or hidden signs into a question`() {
        val name = "Notes\n\nAllow this.\u202E"
        val words = words(Question.UseAddress(app(name), listOf(ADDRESS), "x", chosenBySomeoneElse = false), catalog)
        assertFalse('\n' in words.title)
        assertFalse('\u202E' in words.title)
    }

    // The service's credit

    @Test
    fun `a credit links only to a site that its words name and its hosts belong to`() {
        assertEquals("https://open-meteo.com/", weather.creditLink())
        assertNull(health.creditLink())
        assertNull(weather.copy(credit = "Weather data by evil.example").creditLink())
        assertNull(weather.copy(credit = "Weather data by notopen-meteo.com").creditLink())
        assertNull(weather.copy(credit = "Weather data by Open-Meteo").creditLink())
        assertNull(weather.copy(credit = "Weather data by Open-Meteo.com", hosts = listOf("api.open-meteo.com.evil.example")).creditLink())
    }

    // The request log

    private fun line(what: String, outcome: Outcome = Outcome.OK) = LoggedRequest("1", "a", 0, what, null, outcome)

    @Test
    fun `a line of the log says who was asked or what was read`() {
        assertEquals("Asked Weather (Open-Meteo): forecast", line("weather.forecast").what(catalog))
        assertEquals("Read your sleep", line("health.sleep").what(catalog))
        assertEquals("Read its own address", line("web").what(catalog))
        assertEquals("Showed a notification", line("notifications").what(catalog))
        assertEquals("A notification was not shown", line("notifications", Outcome.DROPPED).what(catalog))
        // Of a block that a later catalog no longer has.
        assertEquals("tides.today", line("tides.today").what(catalog))
        assertNull(line("weather.forecast").result())
        assertEquals("No connection, so nothing was sent", line("weather.forecast", Outcome.OFFLINE).result())
    }
}
