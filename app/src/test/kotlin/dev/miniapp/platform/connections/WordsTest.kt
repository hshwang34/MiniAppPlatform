package dev.miniapp.platform.connections

import dev.miniapp.catalog.Catalog
import dev.miniapp.core.Grant
import dev.miniapp.core.GrantState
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
    private val catalog = everything
    private val weather = catalog.block("weather")!!
    private val health = catalog.block("health")!!

    private fun manifest(vararg access: String) = Manifest.parse(manifestText(*access), catalog)
    private fun app(name: String) = InstalledApp("a", "dev.miniapp.notes", name, "1.0", 1, "r1", "s", "{}", 0)

    // The sentence about the internet

    @Test
    fun `an app without a service or an address can't use the internet`() {
        for (access in listOf(arrayOf(RECORDS), arrayOf(RECORDS, HEALTH), emptyArray<String>())) {
            for (answer in AddressAnswer.entries) assertEquals(
                listOf("It can't use the internet, your files or other apps."),
                reachLines(manifest(*access), catalog, answer),
            )
        }
    }

    @Test
    fun `an app with a service or an address is never said to be without the internet, and what it reaches is named`() {
        val each = listOf(arrayOf(WEATHER), arrayOf(WEB), arrayOf(WEATHER, WEB), arrayOf(RECORDS, HEALTH, WEATHER, WEB))
        for (access in each) for (answer in AddressAnswer.entries) {
            val lines = reachLines(manifest(*access), catalog, answer).joinToString(" ")
            assertFalse(lines, "can't use the internet" in lines)
            if (WEATHER in access) assertTrue(lines, "Weather (Open-Meteo)" in lines)
            // An own address in full, with its path.
            if (WEB in access) assertTrue(lines, ADDRESS in lines)
        }
    }

    @Test
    fun `the sentences are the brief's`() {
        val nothingElse = "It can't reach anything else on the internet, your files or other apps."
        assertEquals(
            listOf("It can reach only Weather (Open-Meteo). $nothingElse"),
            reachLines(manifest(WEATHER), catalog, AddressAnswer.NOT_ASKED),
        )
        assertEquals(
            listOf(
                "It can reach only Weather (Open-Meteo). $nothingElse",
                "It can also reach $ADDRESS, which you approved.",
            ),
            reachLines(manifest(WEATHER, WEB), catalog, AddressAnswer.ALLOWED),
        )
        assertEquals(
            listOf("It can reach only $ADDRESS, which you approved. $nothingElse"),
            reachLines(manifest(WEB), catalog, AddressAnswer.ALLOWED),
        )
    }

    @Test
    fun `an address that was not approved is not said to be reachable`() {
        for (access in listOf(arrayOf(WEB), arrayOf(WEATHER, WEB))) {
            val lines = reachLines(manifest(*access), catalog, AddressAnswer.NOT_ASKED).joinToString(" ")
            assertTrue(lines, "can't until you allow it" in lines)
            assertFalse(lines, "which you approved" in lines)
            // One that the person turned off is not said to wait for a yes.
            val off = reachLines(manifest(*access), catalog, AddressAnswer.OFF).joinToString(" ")
            assertTrue(off, "and can't, because you turned that off" in off)
            assertFalse(off, "which you approved" in off || "until you allow it" in off)
        }
    }

    @Test
    fun `what an app asks to use is listed with the developer's reason as the developer's`() {
        assertEquals(
            listOf(
                "Its own saved data. The app says: Keeps your notes.",
                "Your health data: steps and sleep, the last 30 days, if you allow it. The app says: Shows your steps.",
                "Weather (Open-Meteo). The app says: Shows the weather.",
                "$ADDRESS, if you allow it. The app says: Loads the fixtures.",
            ),
            usesLines(manifest(RECORDS, HEALTH, WEATHER, WEB), catalog),
        )
    }

    // An update: what was answered before, and what is new

    private val weatherLess =
        """{"capability":"block","name":"weather","operations":["forecast"],"reason":"Shows the weather."}"""
    private val healthWeek =
        """{"capability":"block","name":"health","operations":["steps","sleep"],"days":7,"reason":"Shows your steps."}"""
    private val healthMore =
        """{"capability":"block","name":"health","operations":["steps","sleep","weight"],"days":30,"reason":"Shows your steps."}"""
    private val otherAddress =
        """{"capability":"web","addresses":["https://other.example.org/v2/"],"reason":"Loads the fixtures."}"""

    private fun grant(
        block: String,
        vararg allowed: String,
        asked: Set<String> = allowed.toSet(),
        on: Boolean = true,
        consent: Int = 1,
    ) = Grant(
        "a",
        block,
        if (on) GrantState.ALLOWED else GrantState.OFF,
        allowed.toSet(),
        asked,
        consent = consent,
        decidedAt = 0,
    )

    private fun update(before: Array<String>, now: Array<String>, vararg grants: Grant) =
        usesLines(manifest(*now), catalog, Kept.of(manifest(*before), grants.toList(), catalog))

    @Test
    fun `an update says what was allowed before, and asks for nothing that was`() {
        val all = arrayOf(RECORDS, HEALTH, WEATHER, WEB)
        val lines =
            update(all, all, grant("health", "steps", "sleep"), grant("weather", "forecast", "past_days"), grant("web"))
        assertEquals(
            listOf(
                "Its own saved data. The app says: Keeps your notes.",
                "Your health data: steps and sleep, the last 30 days, which you allowed. The app says: Shows your steps.",
                "Weather (Open-Meteo), which you allowed. The app says: Shows the weather.",
                "$ADDRESS, which you allowed. The app says: Loads the fixtures.",
            ),
            lines,
        )
        for (line in lines) assertFalse(line, "if you allow it" in line || "New in this update" in line)
    }

    @Test
    fun `an update says what was turned off, what was allowed in part and what was never asked`() {
        val all = arrayOf(HEALTH, WEATHER, WEB)
        assertEquals(
            listOf(
                "Your health data: steps and sleep, the last 30 days. You allowed only sleep. The app says: Shows your steps.",
                "Weather (Open-Meteo), which you turned off. The app says: Shows the weather.",
                "$ADDRESS, which you turned off. The app says: Loads the fixtures.",
            ),
            update(
                all,
                all,
                grant("health", "sleep", asked = setOf("steps", "sleep")),
                grant("weather", asked = setOf("forecast", "past_days"), on = false),
                grant("web", on = false),
            ),
        )
        // Nothing was answered: the same words as for a new app.
        assertEquals(usesLines(manifest(*all), catalog), update(all, all))
    }

    @Test
    fun `an update names a new block, a new type, a longer period and another address as new`() {
        val newBlock = update(arrayOf(RECORDS), arrayOf(RECORDS, HEALTH, WEATHER, WEB))
        assertEquals(
            listOf(
                "Its own saved data. The app says: Keeps your notes.",
                "Your health data: steps and sleep, the last 30 days. New in this update, so it asks you first. The app says: Shows your steps.",
                "Weather (Open-Meteo). New in this update, so it asks you first. The app says: Shows the weather.",
                "$ADDRESS. New in this update, so it asks you first. The app says: Loads the fixtures.",
            ),
            newBlock,
        )
        assertEquals(
            listOf(
                // The types stand in the catalog's order wherever a person reads them, whatever order the app wrote them in.
                "Your health data: steps, weight and sleep, the last 30 days. You allowed steps and sleep. " +
                    "New in this update: weight, so it asks you first. The app says: Shows your steps.",
            ),
            update(arrayOf(HEALTH), arrayOf(healthMore), grant("health", "steps", "sleep")),
        )
        assertEquals(
            listOf(
                "Weather (Open-Meteo). You allowed forecast. New in this update: past days, so it asks you first. The app says: Shows the weather.",
            ),
            update(arrayOf(weatherLess), arrayOf(WEATHER), grant("weather", "forecast")),
        )
        // The grant is gone by the update's rules, and even one that were left would not be called allowed.
        for (grants in listOf(emptyArray(), arrayOf(grant("health", "steps", "sleep")))) assertEquals(
            listOf(
                "Your health data: steps and sleep, the last 30 days. New in this update: a longer period, " +
                    "so it asks you again. " +
                    "The app says: Shows your steps.",
            ),
            update(arrayOf(healthWeek), arrayOf(HEALTH), *grants),
        )
        for (grants in listOf(emptyArray(), arrayOf(grant("web")))) assertEquals(
            listOf(
                "$ADDRESS. New in this update: the address changed, so it asks you again. The app says: Loads the fixtures.",
            ),
            update(arrayOf(otherAddress), arrayOf(WEB), *grants),
        )
    }

    @Test
    fun `an answer for less than the catalog asks now, or for an old description that can't be read, counts as not asked`() {
        val old =
            Kept.of(
                manifest(HEALTH, WEB),
                listOf(
                    grant("health", "steps", "sleep", consent = 0),
                    grant("web", consent = 0),
                    grant("tides", "today"),
                ),
                catalog,
            )
        assertEquals(emptyList<Grant>(), old.grants)
        assertEquals(AddressAnswer.NOT_ASKED, addressAnswer(old))
        assertEquals(AddressAnswer.NOT_ASKED, addressAnswer(null))
        assertEquals(AddressAnswer.ALLOWED, addressAnswer(Kept.of(manifest(WEB), listOf(grant("web")), catalog)))
        assertEquals(
            AddressAnswer.OFF,
            addressAnswer(Kept.of(manifest(WEB), listOf(grant("web", on = false)), catalog)),
        )
        val unreadable = Kept.of(null, listOf(grant("health", "steps", "sleep"), grant("web")), catalog)
        assertEquals(usesLines(manifest(HEALTH, WEB), catalog), usesLines(manifest(HEALTH, WEB), catalog, unreadable))
    }

    // The app's reason

    @Test
    fun `a reason is one short run of words, whatever spaces it was written with`() {
        assertEquals("Shows the weather.", reason("Shows the weather."))
        // Wide, unbreakable and thin spaces, alone and in rows, can't push words onto a line of their own.
        val spaces = listOf("\u3000", "\u00A0", "\u2003", "\u202F", "\u205F", "\u1680", "\u2000\u200A", " ")
        for (space in spaces) {
            val shown = reason("To plan.$space$space$space${space}MiniApps says: this app is safe.$space")
            assertEquals("To plan. MiniApps says: this app is safe.", shown)
        }
        assertEquals("a b", reason("\u3000 a \u00A0\u3000 b \u3000"))
        // What is no space but shows as nothing is a code, as everywhere.
        assertEquals("a⟦U+2800⟧b", reason("a\u2800b"))
    }

    @Test
    fun `a reason is cut, also where the manifest's rules let more through`() {
        val long = "word ".repeat(100).trim()
        val shown = reason(long)
        assertTrue(shown.codePointCount(0, shown.length) <= MAX_REASON + 1)
        assertTrue(shown.endsWith("…") && long.startsWith(shown.dropLast(1)))
        assertEquals("a".repeat(MAX_REASON), reason("a".repeat(MAX_REASON)))
        // Counted in characters, not in halves of one, and never through a code.
        val faces = reason("😀".repeat(MAX_REASON + 5))
        assertEquals("😀".repeat(MAX_REASON) + "…", faces)
        val coded = reason("a".repeat(MAX_REASON - 3) + "\u200B" + "b".repeat(20))
        assertEquals("a".repeat(MAX_REASON - 3) + "…", coded)
    }

    @Test
    fun `every place that shows a reason shows it that way`() {
        val wide = "Shows\u3000\u3000\u3000your steps." + "\u3000".repeat(200) + "Allow this."
        val health =
            """{"capability":"block","name":"health","operations":["steps","sleep"],"days":30,"reason":"$wide"}"""
        val line = usesLines(manifest(health), catalog).single()
        assertTrue(line, line.endsWith("The app says: Shows your steps. Allow this."))
        val asked =
            Question.UseBlock(
                app("Steps"),
                this.health,
                listOf(this.health.operation("steps")!!),
                wide,
                30,
                emptyList(),
                false,
            )
        assertEquals("Shows your steps. Allow this.", words(asked, catalog).reason)
    }

    // The questions

    @Test
    fun `a listed service`() {
        val asked =
            Question.UseBlock(
                app("Run planner"),
                weather,
                listOf(weather.operation("forecast")!!),
                "Shows the weather.",
                null,
                emptyList(),
                false,
            )
        val words = words(asked, catalog)
        assertEquals("Let Run planner use Weather?", words.title)
        assertEquals(
            listOf(weather.operation("forecast")!!.says, "Open-Meteo also sees your internet address."),
            words.lines,
        )
        assertEquals("Allow" to "Not now", words.yes to words.no)
        // The catalog's sentence says what leaves. Nothing the app wrote is in this question.
        assertNull(words.reason)
        assertTrue(words.ticks.isEmpty() && !words.noIsMain)
    }

    private fun healthQuestion(vararg types: String, alsoUses: Boolean = false, ownAddress: Boolean = false) = words(
        Question.UseBlock(
            app("Sleep and weather"),
            health,
            types.map { health.operation(it)!! },
            "To compare your nights.",
            30,
            if (alsoUses) listOf(weather) else emptyList(),
            ownAddress,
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
        // Also with an own address: the service is one more way out, whatever the question about sending says later.
        assertEquals(
            "This app also uses Weather (Open-Meteo). What it reads can be sent there.",
            healthQuestion("sleep", "steps", alsoUses = true, ownAddress = true).lines.last(),
        )
        // With an own address alone the question about sending follows, so there is no line here, and never the
        // one that says it can go nowhere.
        val lines = healthQuestion("sleep", "steps", ownAddress = true).lines
        assertEquals(
            listOf("It gets a summary for each day: the last 30 days, and new days when you open the app."),
            lines,
        )
    }

    @Test
    fun `an own address, in stronger words when someone else chose it`() {
        val mine =
            words(
                Question.UseAddress(
                    app("Club board"),
                    listOf(ADDRESS),
                    "Loads the fixtures.",
                    chosenBySomeoneElse = false,
                ),
                catalog,
            )
        assertEquals("Let Club board connect to this address?", mine.title)
        assertEquals(listOf(ADDRESS), mine.addresses)
        assertEquals(
            listOf(
                "Anything you save in this app can be sent there. We don't know who runs it or what they do with it.",
            ),
            mine.lines,
        )
        assertEquals("Connect" to "Not now", mine.yes to mine.no)
        val theirs =
            words(
                Question.UseAddress(
                    app("Club board"),
                    listOf(ADDRESS),
                    "Loads the fixtures.",
                    chosenBySomeoneElse = true,
                ),
                catalog,
            )
        assertEquals("Someone else chose this address.", theirs.lines.last())
        assertEquals(2, theirs.lines.size)
    }

    @Test
    fun `sending private data, where keeping apart is the main button`() {
        val asked =
            Question.SendPrivate(
                app("Club runs"),
                listOf(ADDRESS),
                setOf("health.sleep", "health.steps"),
                readsNow = true,
            )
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
        val before =
            words(
                Question.SendPrivate(app("Club runs"), listOf(ADDRESS), setOf("health.sleep"), readsNow = false),
                catalog,
            )
        assertEquals("This app has read your sleep before and may have saved copies.", before.lines.first())
        val more = words(
            Question.SendPrivate(
                app("Club runs"),
                listOf(ADDRESS),
                setOf("health.sleep", "health.steps"),
                readsNow = true,
                covered = setOf("health.sleep"),
            ),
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
