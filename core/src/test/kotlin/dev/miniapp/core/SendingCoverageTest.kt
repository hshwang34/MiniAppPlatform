package dev.miniapp.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A yes to sending private data covers what the question named, and nothing else. Whatever private data comes later
 * is asked about again, by whichever way it comes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SendingCoverageTest {
    private val stepsOnly =
        """{"capability":"block","name":"health","operations":["steps"],"days":30,"reason":"Shows your steps."}"""
    private val steps = setOf("health.steps")
    private val both = setOf("health.steps", "health.sleep")

    /** The address is allowed, and the person says yes to health and to sending at the first use. */
    private suspend fun TestScope.bothAllowed(phone: Phone, app: InstalledApp, types: Set<String>? = null): Page {
        phone.broker.get = { Reply.Ok(json.parseToJsonElement("""{"fixtures":[]}""")) }
        phone.allow(app, Grant.WEB)
        val page = phone.open(app)
        val ticket = page.ticket(params = STEPS)
        runCurrent()
        phone.asker.answer(Answer(allowed = true, operations = types))
        runCurrent()
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertNotNull(page.answer(ticket).data)
        return page
    }

    @Test
    fun `the yes is saved with the kinds and the addresses it named`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        bothAllowed(phone, app, setOf("steps"))
        val question = phone.asker.asked.last() as Question.SendPrivate
        assertEquals(steps, question.kinds)
        assertTrue(question.covered.isEmpty())
        val facts = phone.facts(app)
        assertEquals(Sending.BOTH, facts.sending)
        assertEquals(steps, facts.sendingKinds)
        assertEquals(setOf(ADDRESS), facts.sendingAddresses)
    }

    @Test
    fun `the switch for a type the yes did not name needs its own yes`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        val page = bothAllowed(phone, app, setOf("steps"))
        assertNull(phone.gateway.sendingQuestion(app.appId, "health", setOf("steps")))
        assertRefusal(RefusalCode.ACCESS_OFF) {
            phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("steps", "sleep"))
        }
        assertEquals(setOf("steps"), phone.grant(app, "health")!!.operations)
        assertEquals("ACCESS_OFF", page.refused("blocks/call", SLEEP))
        val question = phone.gateway.sendingQuestion(app.appId, "health", setOf("steps", "sleep"))!!
        assertEquals(both, question.kinds)
        assertEquals(steps, question.covered)
        assertEquals(listOf(ADDRESS), question.addresses)
        phone.gateway.setBlockAccess(
            app.appId,
            "health",
            on = true,
            operations = setOf("steps", "sleep"),
            sendPrivate = question,
        )
        assertEquals(both, phone.facts(app).sendingKinds)
        assertNull(phone.gateway.sendingQuestion(app.appId, "health", setOf("steps", "sleep")))
        val ticket = page.ticket(params = SLEEP)
        runCurrent()
        assertNotNull(page.answer(ticket).data)
    }

    @Test
    fun `an update that adds a health type asks about sending again, before that type is read`() = runTest {
        for (yes in listOf(true, false)) {
            val phone = Phone(backgroundScope)
            bothAllowed(phone, phone.install(stepsOnly, WEB))
            val updated = phone.install(stepsOnly.replace("[\"steps\"]", "[\"steps\",\"sleep\"]"), WEB, versionCode = 2)
            val page = phone.open(updated)
            val asked = phone.asker.asked.size
            val ticket = page.ticket(params = SLEEP)
            runCurrent()
            assertEquals(listOf("sleep"), (phone.asker.question as Question.UseBlock).operations.map { it.name })
            phone.asker.answer(Answer(allowed = true))
            runCurrent()
            val question = phone.asker.question as Question.SendPrivate
            assertEquals(both, question.kinds)
            assertEquals(steps, question.covered)
            // Only the steps of before were read.
            assertEquals(listOf("steps"), phone.health.requests.map { it.operation })
            phone.asker.answer(Answer(allowed = yes))
            runCurrent()
            val facts = phone.facts(updated)
            assertEquals(Sending.BOTH, facts.sending)
            if (yes) {
                assertNotNull(page.answer(ticket).data)
                assertEquals(both, facts.sendingKinds)
            } else {
                assertEquals("ACCESS_OFF", page.answer(ticket).reason)
                // What was agreed before goes on. Only the new type stays off, and the app never held it.
                assertEquals(steps, facts.sendingKinds)
                assertEquals(steps, facts.privateKinds)
                assertEquals(setOf("steps"), phone.grant(updated, "health")!!.operations)
                assertEquals("ACCESS_OFF", page.refused("blocks/call", SLEEP))
                assertEquals(listOf("steps"), phone.health.requests.map { it.operation })
            }
            val again = page.ticket(params = STEPS)
            val get = page.ticket("web/get", FIXTURES)
            runCurrent()
            assertEquals(setOf(again, get), page.later().filter { it.data != null }.map { it.ticket }.toSet())
            assertEquals(asked + 2, phone.asker.asked.size)
        }
    }

    @Test
    fun `an update that adds a private block asks about sending again, before that block is read`() = runTest {
        val phone = Phone(backgroundScope, catalogWith { it + LOCATION })
        bothAllowed(phone, phone.install(HEALTH, WEB))
        val updated = phone.install(HEALTH, WEB, FOLLOW, versionCode = 2)
        val page = phone.open(updated)
        val watch = page.ticket(params = WATCH)
        runCurrent()
        assertEquals("location", (phone.asker.question as Question.UseBlock).block.name)
        phone.asker.answer(Answer(allowed = true, choice = "approximate"))
        runCurrent()
        val question = phone.asker.question as Question.SendPrivate
        assertEquals(both + "location.watch", question.kinds)
        assertEquals(both, question.covered)
        assertEquals(0, phone.location.watching)
        assertTrue(phone.location.requests.isEmpty())
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertEquals(1, phone.location.watching)
        phone.location.events.tryEmit(position())
        runCurrent()
        assertNotNull(page.answer(watch).data)
        assertEquals(both + "location.watch", phone.facts(updated).sendingKinds)
    }

    @Test
    fun `what an assistant copied into an app is asked about before its address is read again`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        val page = bothAllowed(phone, app)
        phone.broker.urls.clear()
        val asked = phone.asker.asked.size
        // An assistant that had read where the person was changed this app.
        phone.store.transaction {
            it.putFacts(
                app.appId,
                it.facts(app.appId).let { facts -> facts.copy(privateKinds = facts.privateKinds + "location.watch") },
            )
        }
        val ticket = page.ticket("web/get", FIXTURES)
        runCurrent()
        // The address itself was agreed to, so only the sending is asked.
        val question = phone.asker.question as Question.SendPrivate
        assertEquals(asked + 1, phone.asker.asked.size)
        assertEquals(both + "location.watch", question.kinds)
        assertEquals(both, question.covered)
        assertTrue(phone.broker.urls.isEmpty())
        phone.asker.answer(Answer(allowed = false))
        runCurrent()
        assertEquals("ACCESS_OFF", page.answer(ticket).reason)
        assertTrue(phone.broker.urls.isEmpty())
        assertEquals(GrantState.OFF, phone.grant(app, Grant.WEB)!!.state)
        assertEquals(Sending.APART, phone.facts(app).sending)
        assertTrue(phone.facts(app).sendingKinds.isEmpty())
        // Health goes on, because nothing leaves the phone any more.
        val steps = page.ticket(params = STEPS)
        runCurrent()
        assertNotNull(page.answer(steps).data)
    }

    @Test
    fun `the answer on the access screen covers what the app holds then, and no more`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(HEALTH, WEB)
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("steps"))
        phone.allowSending(app)
        phone.allow(app, Grant.WEB)
        assertEquals(steps, phone.facts(app).sendingKinds)
        assertRefusal(RefusalCode.ACCESS_OFF) { phone.gateway.setBlockAccess(app.appId, "health", on = true) }
        // Off and on again for what was covered asks nothing.
        phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = false)
        assertNull(phone.gateway.sendingQuestion(app.appId, Grant.WEB))
        phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = true)
    }

    // A yes is for the question that was shown

    private val nothingMore =
        """{"capability":"block","name":"health","operations":["steps","sleep","weight"],"days":30,"reason":"Shows your steps."}"""

    /** Health with only steps on, the address on, and a yes to sending the steps. */
    private suspend fun stepsAndAddress(phone: Phone, vararg access: String): InstalledApp {
        val app = phone.install(*access)
        phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = setOf("steps"))
        phone.allowSending(app)
        phone.allow(app, Grant.WEB)
        return app
    }

    @Test
    fun `an update that changes the address between the question and the yes leaves nothing allowed`() = runTest {
        val phone = Phone(backgroundScope)
        val app = stepsAndAddress(phone, HEALTH, WEB)
        val all = setOf("steps", "sleep")
        val forSwitch = phone.gateway.sendingQuestion(app.appId, "health", all)!!
        phone.gateway.setBlockAccess(app.appId, Grant.WEB, on = false)
        phone.gateway.answerAboutSending(app.appId, Sending.APART)
        val forAnswer = phone.gateway.sendingQuestion(app.appId, Grant.WEB)!!
        assertEquals(listOf(ADDRESS), forAnswer.addresses)
        // While the question is on the screen, the app is updated and reads from somewhere else.
        val updated = phone.install(HEALTH, WEB.replace("/v1/", "/v2/"), versionCode = 2)
        val before = phone.grant(updated, "health")
        assertRefusal(RefusalCode.ACCESS_OFF) {
            phone.gateway.setBlockAccess(updated.appId, "health", on = true, operations = all, sendPrivate = forSwitch)
        }
        assertRefusal(RefusalCode.ACCESS_OFF) {
            phone.gateway.answerAboutSending(updated.appId, Sending.BOTH, forAnswer)
        }
        assertRefusal(RefusalCode.ACCESS_OFF) {
            phone.gateway.setBlockAccess(updated.appId, Grant.WEB, on = true, sendPrivate = forAnswer)
        }
        assertEquals(before, phone.grant(updated, "health"))
        assertNull(phone.grant(updated, Grant.WEB))
        val facts = phone.facts(updated)
        assertTrue(facts.sending != Sending.BOTH && facts.sendingKinds.isEmpty() && facts.sendingAddresses.isEmpty())
        // The question as it stands now names the new address, and a yes to that one counts.
        val now = phone.gateway.sendingQuestion(updated.appId, Grant.WEB)!!
        assertEquals(listOf("https://api.example.org/v2/"), now.addresses)
        phone.gateway.setBlockAccess(updated.appId, Grant.WEB, on = true, sendPrivate = now)
        assertEquals(setOf("https://api.example.org/v2/"), phone.facts(updated).sendingAddresses)
    }

    @Test
    fun `an update that adds a kind between the question and the yes leaves nothing allowed`() = runTest {
        val phone = Phone(backgroundScope)
        val app = stepsAndAddress(phone, HEALTH, WEB)
        val question = phone.gateway.sendingQuestion(app.appId, "health", null)!!
        assertEquals(both, question.kinds)
        // The update asks for one more type. The switch means "all the app asks for", and that is more now.
        val updated = phone.install(nothingMore, WEB, versionCode = 2)
        assertRefusal(RefusalCode.ACCESS_OFF) {
            phone.gateway.setBlockAccess(updated.appId, "health", on = true, sendPrivate = question)
        }
        assertEquals(setOf("steps"), phone.grant(updated, "health")!!.operations)
        assertEquals(steps, phone.facts(updated).sendingKinds)
        assertEquals(steps, phone.facts(updated).privateKinds)
        // Even for only what the old question named: it was asked about another version of the app.
        assertRefusal(RefusalCode.ACCESS_OFF) {
            phone.gateway.setBlockAccess(
                updated.appId,
                "health",
                on = true,
                operations = setOf("steps", "sleep"),
                sendPrivate = question,
            )
        }
        assertEquals(setOf("steps"), phone.grant(updated, "health")!!.operations)
    }

    @Test
    fun `a kind the app got between the question and the yes is not covered by it`() = runTest {
        val phone = Phone(backgroundScope)
        val app = stepsAndAddress(phone, RECORDS, HEALTH, WEB)
        val all = setOf("steps", "sleep")
        val question = phone.gateway.sendingQuestion(app.appId, "health", all)!!
        // Meanwhile an assistant that had read where the person was changed this app.
        phone.store.transaction {
            it.putFacts(
                app.appId,
                it.facts(app.appId).let { facts -> facts.copy(privateKinds = facts.privateKinds + "location.watch") },
            )
        }
        assertRefusal(RefusalCode.ACCESS_OFF) {
            phone.gateway.setBlockAccess(app.appId, "health", on = true, operations = all, sendPrivate = question)
        }
        assertRefusal(RefusalCode.ACCESS_OFF) { phone.gateway.answerAboutSending(app.appId, Sending.BOTH, question) }
        assertRefusal(RefusalCode.ACCESS_OFF) { phone.gateway.answerAboutSending(app.appId, Sending.BOTH) }
        assertEquals(setOf("steps"), phone.grant(app, "health")!!.operations)
        assertEquals(steps, phone.facts(app).sendingKinds)
    }

    @Test
    fun `at first use, a yes does not cover a kind the app got while the question was open`() = runTest {
        val phone = Phone(backgroundScope)
        val app = phone.install(RECORDS, HEALTH, WEB)
        phone.allow(app, Grant.WEB)
        val page = phone.open(app)
        val ticket = page.ticket(params = STEPS)
        runCurrent()
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        assertEquals(both, (phone.asker.question as Question.SendPrivate).kinds)
        phone.store.transaction {
            it.putFacts(app.appId, it.facts(app.appId).copy(privateKinds = setOf("location.watch")))
        }
        phone.asker.answer(Answer(allowed = true))
        runCurrent()
        // Nothing was decided, so nothing was read, and the next call asks again.
        assertEquals("ACCESS_OFF", page.answer(ticket).reason)
        assertTrue(phone.health.requests.isEmpty())
        assertNull(phone.grant(app, "health"))
        assertNull(phone.facts(app).sending)
        page.ticket(params = STEPS)
        runCurrent()
        assertTrue(phone.asker.question is Question.UseBlock)
    }
}
