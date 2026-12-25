package dev.miniapp.platform.install

import dev.miniapp.platform.connections.everything
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.GrantState
import dev.miniapp.platform.connections.ADDRESS
import dev.miniapp.platform.connections.AddressAnswer
import dev.miniapp.platform.connections.HEALTH
import dev.miniapp.platform.connections.RECORDS
import dev.miniapp.platform.connections.TestPhone
import dev.miniapp.platform.connections.WEATHER
import dev.miniapp.platform.connections.WEB
import dev.miniapp.platform.connections.addressAnswer
import dev.miniapp.platform.connections.reachLines
import dev.miniapp.platform.connections.usesLines
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the question about an update is told: the person's answers as the update will leave them. */
class UpdatePlanTest {
    private val healthMore =
        """{"capability":"block","name":"health","operations":["steps","sleep","weight"],"days":30,"reason":"Shows your steps."}"""
    private val otherAddress = """{"capability":"web","addresses":["https://other.example.org/v2/"],"reason":"Loads the fixtures."}"""

    private fun installer(phone: TestPhone) = Installer(
        phone.store, phone.gateway, phone.reader, phone.clock,
        NewApps(object : NewApps.Kept {
            override fun read() = emptyList<String>()
            override fun write(appIds: List<String>) = Unit
        }),
        everything,
    )

    private fun lines(plan: InstallPlan) = usesLines(plan.pkg.manifest, everything, plan.kept) +
        reachLines(plan.pkg.manifest, everything, addressAnswer(plan.kept))

    @Test
    fun `a new app has no answers, and everything is still to be asked`() = runTest {
        val phone = TestPhone(backgroundScope)
        val plan = installer(phone).check(phone.pack(RECORDS, HEALTH, WEB))
        assertNull(plan.kept)
        val lines = lines(plan).joinToString(" ")
        assertTrue(lines, "Your health data: steps and sleep, the last 30 days, if you allow it." in lines)
        assertTrue(lines, "It asks to reach $ADDRESS, and can't until you allow it." in lines)
    }

    @Test
    fun `an update is told what was allowed, and its question does not ask for it again`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEATHER, WEB)
        phone.gateway.setBlockAccess(app.appId, "weather", on = true)
        phone.gateway.setBlockAccess(app.appId, "web", on = true)
        phone.gateway.setBlockAccess(app.appId, "health", on = false)
        val plan = installer(phone).check(phone.pack(RECORDS, HEALTH, WEATHER, WEB, version = 2))
        assertEquals(GrantState.ALLOWED, plan.kept!!.grant("weather")!!.state)
        assertEquals(GrantState.OFF, plan.kept!!.grant("health")!!.state)
        assertEquals(AddressAnswer.ALLOWED, addressAnswer(plan.kept))
        val lines = lines(plan)
        assertEquals(
            listOf(
                "Its own saved data. The developer says: Keeps your notes.",
                "Your health data: steps and sleep, the last 30 days, which you turned off. The developer says: Shows your steps.",
                "Weather (Open-Meteo), which you allowed. The developer says: Shows the weather.",
                "$ADDRESS, which you allowed. The developer says: Loads the fixtures.",
                "It can reach only Weather (Open-Meteo). It can't reach anything else on the internet, your files or other mini-apps.",
                "It can also reach $ADDRESS, which you approved.",
            ),
            lines,
        )
        for (line in lines) assertFalse(line, "if you allow it" in line || "until you allow it" in line)
    }

    @Test
    fun `what an update adds is new, and an address it changes is not called approved`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        phone.gateway.setBlockAccess(app.appId, "health", on = true)
        val plan = installer(phone).check(phone.pack(RECORDS, healthMore, WEATHER, otherAddress, version = 2))
        // The update's own rules ran: the new type was never asked, and nothing stands for the new address.
        assertNull(plan.kept!!.grant("web"))
        assertEquals(setOf("steps", "sleep"), plan.kept!!.grant("health")!!.asked)
        assertEquals(
            listOf(
                "Its own saved data. The developer says: Keeps your notes.",
                "Your health data: steps, weight and sleep, the last 30 days. You allowed steps and sleep. " +
                    "New in this update: weight, so it asks you first. The developer says: Shows your steps.",
                // The person allowed health when the app had no service. Now what it reads can go to one.
                "Weather (Open-Meteo). New in this update, so it asks you first. This app also reads your health data. " +
                    "It can be sent there. The developer says: Shows the weather.",
                "https://other.example.org/v2/. New in this update: the address changed, so it asks you again. " +
                    "The developer says: Loads the fixtures.",
                "It can reach only Weather (Open-Meteo). It can't reach anything else on the internet, your files or other mini-apps.",
                "It also asks to reach https://other.example.org/v2/, and can't until you allow it.",
            ),
            lines(plan),
        )
    }

    @Test
    fun `an address that was approved and then changed by the update is asked again`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, WEB)
        phone.gateway.setBlockAccess(app.appId, "web", on = true)
        val plan = installer(phone).check(phone.pack(RECORDS, otherAddress, version = 2))
        assertNull(plan.kept!!.grant("web"))
        val lines = lines(plan).joinToString(" ")
        assertTrue(lines, "New in this update: the address changed, so it asks you again." in lines)
        assertFalse(lines, "which you approved" in lines || "which you allowed" in lines)
    }

    @Test
    fun `looking at an update changes no answer`() = runTest {
        val phone = TestPhone(backgroundScope)
        val app = phone.install(RECORDS, WEB)
        phone.gateway.setBlockAccess(app.appId, "web", on = true)
        val before = phone.gateway.appAccess(app.appId)
        installer(phone).check(phone.pack(RECORDS, otherAddress, version = 2))
        assertEquals(before, phone.gateway.appAccess(app.appId))
        assertEquals(1, phone.gateway.app(app.appId).versionCode)
    }
}
