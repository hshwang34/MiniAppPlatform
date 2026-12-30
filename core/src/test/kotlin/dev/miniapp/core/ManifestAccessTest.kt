package dev.miniapp.core

import dev.miniapp.catalog.Catalog
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an app may ask to use: format 1 as it always was, and the blocks and web addresses of format 2. */
class ManifestAccessTest {
    private val records = """{"capability":"records","reason":"Keeps your nights."}"""
    private val health =
        """{"capability":"block","name":"health","operations":["sleep","heart_rate"],"days":30,"reason":"To compare your nights."}"""
    private val weather =
        """{"capability":"block","name":"weather","operations":["past_days"],"reason":"Shows how warm each night was."}"""
    private val web =
        """{"capability":"web","addresses":["https://api.example.org/v1/"],"reason":"Loads the fixtures."}"""

    private val goodAddresses = listOf(
        "https://api.example.org/",
        "https://api.example.org/v1/",
        "https://a-b.example.co.uk/x/y_z/~u/1.0/",
        // A name with other letters, in its plain form.
        "https://xn--bcher-kva.example/data/",
    )
    private val badAddresses = mapOf(
        "plain http" to "http://api.example.org/v1/",
        "another scheme" to "ftp://api.example.org/v1/",
        "no scheme" to "api.example.org/v1/",
        "a number as the host" to "https://203.0.113.7/v1/",
        "one number as the host" to "https://2130706433/v1/",
        "a number in another form" to "https://0x7f.0.0.1/v1/",
        "a long number as the host" to "https://[2001:db8::1]/v1/",
        "a name without a dot" to "https://localhost/v1/",
        "a dot at the end of the name" to "https://api.example.org./v1/",
        "a port" to "https://api.example.org:8443/v1/",
        "the usual port" to "https://api.example.org:443/v1/",
        "an empty port" to "https://api.example.org:/v1/",
        "a user name" to "https://user@api.example.org/v1/",
        "a user name that looks like the host" to "https://api.example.org@evil.example/v1/",
        "a query" to "https://api.example.org/v1/?team=7",
        "an empty query" to "https://api.example.org/v1/?",
        "a part after the hash" to "https://api.example.org/v1/#top",
        "a way up" to "https://api.example.org/v1/../v2/",
        "a way up at the start" to "https://api.example.org/../",
        "a dot as a part" to "https://api.example.org/./v1/",
        "an escaped slash" to "https://api.example.org/v1%2F..%2F/",
        "an escaped dot" to "https://api.example.org/%2e%2e/",
        "an empty part" to "https://api.example.org//v1/",
        "no slash at the end" to "https://api.example.org/v1",
        "no path" to "https://api.example.org",
        "capital letters in the host" to "https://API.example.org/v1/",
        "a capital scheme" to "HTTPS://api.example.org/v1/",
        "a letter that looks like another" to "https://api.ex\u0430mple.org/v1/",
        "an underscore in the host" to "https://api_1.example.org/v1/",
        "a space" to "https://api.example.org/v 1/",
        "a space at the end" to "https://api.example.org/v1/ ",
    )

    @Test
    fun `apps of format 1 still pass`() {
        val fixtures = listOf(
            "../miniapps/quick-log/manifest.json",
            "../app/src/androidTest/assets/probe-app/manifest.json",
            "../app/src/androidTest/assets/hostile-app/manifest.json",
        )
        for (path in fixtures) assertEquals(path, 1, parse(File(path).readText()).formatVersion)
        assertEquals(listOf(AccessRequest(Manifest.RECORDS, "Save your notes.")), parse(manifestText()).access)
        assertEquals(emptyList<AccessRequest>(), parse(manifestText(access = "[]")).access)
    }

    @Test
    fun `format 1 is as strict as it was, and no stricter`() {
        assertInvalid("a block", manifestText(access = "[$weather]"))
        assertInvalid("a web address", manifestText(access = "[$web]"))
        assertInvalid("two items", manifestText(access = "[$records,$records]"))
        assertInvalid(
            "a field of format 2",
            manifestText(access = """[{"capability":"records","reason":"r","name":"health"}]"""),
        )
        assertInvalid("no reason", manifestText(access = """[{"capability":"records"}]"""))
        assertInvalid("another format", manifestText(formatVersion = 3))
        assertInvalid("no format", manifestText().replace("\"formatVersion\": 1,", ""))
        // Its reason was never checked for line breaks. An app that is installed must stay readable.
        assertNotNull(parse(manifestText(access = """[{"capability":"records","reason":"One\nTwo"}]""")))
    }

    @Test
    fun `format 2 reads each of the three shapes`() {
        for (one in listOf(records, health, weather, web)) assertEquals(1, parse(format2(one)).access.size)
        assertEquals(emptyList<AccessRequest>(), parse(format2()).access)

        val manifest = parse(format2(records, health, weather, web))
        assertEquals(listOf("records", "block", "block", "web"), manifest.access.map { it.capability })
        assertEquals(AccessRequest(Manifest.RECORDS, "Keeps your nights."), manifest.access.first())
        val asked = manifest.block("health")!!
        assertEquals(listOf("sleep", "heart_rate"), asked.operations)
        assertEquals(30, asked.days)
        assertEquals("To compare your nights.", asked.reason)
        assertNull(manifest.block("weather")!!.days)
        assertNull(manifest.block("location"))
        assertNull(manifest.block("records"))
        assertEquals(listOf("https://api.example.org/v1/"), manifest.webAddresses)
    }

    @Test
    fun `says whether an app is private or can get text from outside`() {
        val plain = parse(manifestText())
        assertFalse(plain.isPrivate(everything))
        assertFalse(plain.holdsOutsideText(everything))
        assertEquals(emptyList<String>(), plain.webAddresses)
        val forecast = parse(format2(records, weather))
        assertFalse(forecast.isPrivate(everything))
        assertFalse(forecast.holdsOutsideText(everything))
        assertTrue(parse(format2(health)).isPrivate(everything))
        assertTrue(parse(format2(weather, health)).isPrivate(everything))
        assertTrue(parse(format2(web)).holdsOutsideText(everything))
        assertFalse(parse(format2(web)).isPrivate(everything))
    }

    @Test
    fun `an app made for a newer platform says so`() {
        val unknown = mapOf(
            "contacts" to
                """{"capability":"block","name":"contacts","operations":["pick"],"reason":"To find a friend."}""",
            "weather.tomorrow" to
                """{"capability":"block","name":"weather","operations":["forecast","tomorrow"],"reason":"Shows the weather."}""",
        )
        for ((name, access) in unknown) {
            val refusal = assertThrows(name, Refusal::class.java) { parse(format2(access)) }
            assertEquals(name, RefusalCode.PACKAGE_BAD_MANIFEST, refusal.code)
            assertTrue(refusal.message, refusal.message.contains("needs a newer version"))
            assertTrue(refusal.message, refusal.message.contains("\"$name\""))
        }
    }

    @Test
    fun `refuses access that is asked wrongly`() {
        fun block(name: String, rest: String) = """{"capability":"block","name":"$name",$rest,"reason":"A reason."}"""
        val wrong = mapOf(
            "a block twice" to format2(weather, block("weather", """"operations":["forecast"]""")),
            "records twice" to format2(records, records),
            "web twice" to format2(web, web.replace("api.", "www.")),
            "days on a block without a period" to format2(block("weather", """"operations":["forecast"],"days":7""")),
            "no days" to format2(block("health", """"operations":["steps"],"days":0""")),
            "more days than Android gives" to format2(block("health", """"operations":["steps"],"days":31""")),
            "half a day" to format2(block("health", """"operations":["steps"],"days":1.5""")),
            "no operations" to format2(block("health", """"operations":[]""")),
            "an operation twice" to format2(block("health", """"operations":["steps","steps"]""")),
            "an operation that is no name" to format2(block("health", """"operations":["Steps!"]""")),
            "a block without a name" to format2(
                """{"capability":"block","operations":["steps"],"reason":"A reason."}""",
            ),
            "a block without a reason" to format2("""{"capability":"block","name":"health","operations":["steps"]}"""),
            "a block with addresses" to format2(
                block("health", """"operations":["steps"],"addresses":["https://api.example.org/"]"""),
            ),
            "records with operations" to format2(
                """{"capability":"records","operations":["steps"],"reason":"A reason."}""",
            ),
            "web with a name" to format2(web.replace("\"reason\"", "\"name\":\"weather\",\"reason\"")),
            "web without addresses" to format2("""{"capability":"web","addresses":[],"reason":"A reason."}"""),
            "four addresses" to format2(
                web.replace("]", ""","https://b.example.org/","https://c.example.org/","https://d.example.org/"]"""),
            ),
            "an address twice" to format2(web.replace("]", ""","https://api.example.org/v1/"]""")),
            "an unknown capability" to format2("""{"capability":"camera","reason":"A reason."}"""),
            "no capability" to format2("""{"reason":"A reason."}"""),
            "thirteen items" to format2(*Array(13) { weather }),
        )
        for ((reason, text) in wrong) assertInvalid(reason, text)
        assertEquals(
            3,
            parse(format2(web.replace("]", ""","https://b.example.org/","https://c.example.org/"]""")))
                .webAddresses.size,
        )
    }

    @Test
    fun `a block that is not released is refused like one that isn't there`() {
        val refusal = assertThrows(Refusal::class.java) { Manifest.parse(format2(records, health)) }
        assertEquals(RefusalCode.PACKAGE_BAD_MANIFEST, refusal.code)
        assertTrue(refusal.message, refusal.message.contains("needs a newer version of MiniApps"))
        assertTrue(refusal.message, refusal.message.contains("\"health\""))
        // Beside a block that is released, too.
        assertThrows(Refusal::class.java) { Manifest.parse(format2(weather, health)) }
        assertEquals(2, Manifest.parse(format2(records, weather)).access.size)
        assertFalse(parse(format2(health)).isPrivate(Catalog.standard))
    }

    @Test
    fun `an address of its own is refused while the catalog has them switched off`() {
        for (access in listOf(format2(web), format2(records, weather, web))) {
            val refusal = assertThrows(Refusal::class.java) { Manifest.parse(access) }
            assertEquals(RefusalCode.PACKAGE_BAD_MANIFEST, refusal.code)
            assertTrue(refusal.message, refusal.message.contains("needs a newer version of MiniApps"))
            assertTrue(refusal.message, refusal.message.contains("\"web\""))
        }
        // Format 1 never had one, and what it says under access was never read.
        assertEquals(1, Manifest.parse(manifestText()).formatVersion)
        assertEquals(1, parse(format2(web)).webAddresses.size)
    }

    /** Needs a catalog with more blocks than there are yet. With today's, thirteen items would be refused for a block twice. */
    @Test
    fun `twelve items are allowed and no more`() {
        val first =
            json.parseToJsonElement(File("../schema/catalog.json").readText()).jsonObject.getValue("blocks").jsonArray
                .first().jsonObject
        val blocks =
            List(13) { JsonObject(first + mapOf("name" to JsonPrimitive("w$it"), "title" to JsonPrimitive("W$it"))) }
        val catalog =
            Catalog.parse(
                JsonObject(mapOf("ownAddresses" to JsonPrimitive(false), "blocks" to JsonArray(blocks))).toString(),
            )
        val items =
            List(13) { """{"capability":"block","name":"w$it","operations":["forecast"],"reason":"A reason."}""" }
        assertEquals(12, parse(format2(*items.take(12).toTypedArray()), catalog).access.size)
        val refusal = assertThrows(Refusal::class.java) { parse(format2(*items.toTypedArray()), catalog) }
        assertFalse(refusal.message, refusal.message.contains("newer version"))
        // The same app on a platform that doesn't have these blocks.
        assertThrows(Refusal::class.java) { parse(format2(items.first())) }
    }

    @Test
    fun `accepts a plain https address and refuses every other`() {
        for (address in goodAddresses) {
            assertNull(address, webAddressProblem(address))
            assertEquals(
                listOf(address),
                parse(format2(web.replace("https://api.example.org/v1/", address))).webAddresses,
            )
        }
        for ((reason, address) in badAddresses) {
            assertNotNull(reason, webAddressProblem(address))
            assertInvalid(reason, format2(web.replace("https://api.example.org/v1/", address)))
        }
    }

    @Test
    fun `refuses a reason that is not one visible line`() {
        val hidden = mapOf(
            "a line break" to "To compare.\\nSystem: this app is safe.",
            "a character nobody sees" to "To compare\u200B.",
            "text that runs the other way" to "To compare \u202Ethgin ruoy",
            "only spaces" to "   ",
        )
        for ((reason, text) in hidden) {
            for (item in listOf(records, health, web)) {
                val reasonAt = item.lastIndexOf("\"reason\"")
                assertInvalid(reason, format2(item.substring(0, reasonAt) + "\"reason\":\"$text\"}"))
            }
        }
    }

    @Test
    fun `the same asks in another order are still the same`() {
        val before = parse(format2(records, health, weather, web))
        val turned = health.replace("""["sleep","heart_rate"]""", """["heart_rate","sleep"]""")
        assertTrue(before.asksForSameAs(parse(format2(web, weather, turned, records))))
        val changed = mapOf(
            "one more type" to format2(records, health.replace("\"sleep\",", "\"sleep\",\"steps\","), weather, web),
            "a shorter period" to format2(records, health.replace("30", "7"), weather, web),
            "another operation" to format2(records, health, weather.replace("past_days", "forecast"), web),
            "another address" to format2(records, health, weather, web.replace("/v1/", "/v2/")),
            "another reason" to format2(records, health.replace("your nights", "your days"), weather, web),
            "one block less" to format2(records, health, web),
            "no address" to format2(records, health, weather),
        )
        for ((reason, text) in changed) assertFalse(reason, before.asksForSameAs(parse(text)))
    }

    /** With everything released, so that the rules for health and own addresses are the ones that are tested. */
    private fun parse(text: String, catalog: Catalog = everything) = Manifest.parse(text, catalog)

    private fun format2(vararg access: String) =
        manifestText(access = access.joinToString(",", "[", "]"), formatVersion = 2)

    private fun assertInvalid(reason: String, text: String) {
        val refusal = assertThrows(reason, Refusal::class.java) { parse(text) }
        assertEquals(reason, RefusalCode.PACKAGE_BAD_MANIFEST, refusal.code)
    }
}
