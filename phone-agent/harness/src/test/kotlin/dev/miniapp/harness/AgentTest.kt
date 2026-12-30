package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTest {
    private val requests = mutableListOf<ModelRequest>()
    private val ran = mutableListOf<Call>()

    private fun agent(vararg replies: ModelReply, result: String = "{}", think: Boolean = false) = Agent(
        model = {
            requests += it
            replies[requests.size - 1]
        },
        finder = { _, _ -> listOf(addWalk, findWalk, changeWalk) },
        runner = { _, call, _ ->
            ran += call
            Ran.Done(json(result))
        },
        dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
        secondLook = if (think) SecondLook.ALWAYS else SecondLook.NEVER,
    )

    private val found = """{"items": [{"_id": "w1", "_version": 2, "km": 5}]}"""
    private val search = ModelReply("", listOf(Call("walks/find-walk", json("{}"))))
    private val toSix =
        ModelReply("", listOf(Call("walks/change-walk", json("""{"_id": "w1", "_version": 2, "km": 6}"""))))

    /** Searching offers the change, as the gateway does. [asked] is what is looked up when the model asks at once. */
    private fun finding(vararg replies: ModelReply, asked: Looked? = null) = Agent(
        model = {
            requests += it
            replies[requests.size - 1]
        },
        finder = { _, _ -> listOf(addWalk, findWalk, findShoe) },
        runner = object : ToolRunner {
            override suspend fun run(requestId: String, call: Call, situation: Situation): Ran {
                ran += call
                return if (call.tool == "walks/find-walk") Ran.Done(
                    json(found),
                    next = listOf(changeWalk),
                    finished = setOf(call.tool),
                ) else Ran.Done(json("{}"))
            }
            override suspend fun lookBeforeAsking(situation: Situation) = asked
        },
        dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
        secondLook = SecondLook.ALWAYS,
    )
    private val findShoe = findWalk.copy(name = "walks/find-shoe")

    @Test fun `a good change stays when thinking only leads to another search`() = runTest {
        val elsewhere = ModelReply("", listOf(Call("walks/find-shoe", json("{}"))))
        val outcome = finding(search, toSix, elsewhere).answer("It was 6 km in the end")
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals(toSix.calls.single(), ran.last())
    }

    @Test fun `an offer to change what the person told becomes the change, once`() = runTest {
        val offer = ModelReply("I found a walk of 5 km. Should I change it?", emptyList())
        val outcome = finding(search, offer, toSix).answer("The 5 km walk was 6 in the end")
        assertEquals(Ending.CHANGED, outcome.ending)
        assertTrue(requests.last().think)
        requests.clear()
        ran.clear()
        // It still can't tell, so the person decides.
        assertEquals(offer.text, finding(search, offer, offer).answer("The 5 km walk was 6 in the end").text)
        requests.clear()
        ran.clear()
        // A question is never pushed towards a change.
        assertEquals(offer.text, finding(search, offer).answer("How long was the walk").text)
    }

    @Test fun `talking about the found item is not enough when the person told something new`() = runTest {
        val talks = ModelReply("Your walk of 5 km is saved.", emptyList())
        assertEquals(Ending.CHANGED, finding(search, talks, toSix).answer("The 5 km walk was 6 in the end").ending)
        // Then there is only the change left to do.
        assertTrue(requests.last().tools.all { it.changes })
        // The item is named by its id, and its text never gets into what code tells the model.
        assertEquals(json(found).items().single()["_id"], requests.last().about)
        assertFalse("5" in requests.last().correction!!)
        requests.clear()
        ran.clear()
        assertEquals(talks.text, finding(search, talks).answer("How long was it?").text)
        requests.clear()
        ran.clear()
        // A question with something told beside it: only when the model offers it.
        assertEquals(talks.text, finding(search, talks).answer("Why is it 5 km? It was 6").text)
        requests.clear()
        ran.clear()
        val offers = ModelReply("It says 5 km. Let me know if I should make it 6.", emptyList())
        assertEquals(Ending.CHANGED, finding(search, offers, toSix).answer("Why is it 5 km? It was 6").ending)
    }

    @Test fun `nothing is pushed for a question in other words, for a thought, or when the item isn't clear`() = runTest {
        val talks = ModelReply("Your walk of 5 km is saved.", emptyList())
        for (said in listOf(
            "Remind me how far the 5 km walk went",
            "Maybe I walk the 5 km again some time",
            "I wonder about the 5 km walk",
            "And is the 5 km walk saved",
            "It was longer in the end",
        )) {
            requests.clear()
            ran.clear()
            assertEquals(said, talks.text, finding(search, talks).answer(said).text)
            assertEquals(said, listOf(search.calls.single()), ran)
        }
    }

    @Test fun `the push to change something only offers a deletion when the person spoke of one`() = runTest {
        val remove = changeWalk.copy(name = "walks/delete-walk")
        suspend fun offered(said: String): Set<String> {
            requests.clear()
            val replies =
                listOf(search, ModelReply("Your walk is saved.", emptyList()), ModelReply("Which one?", emptyList()))
            Agent(
                {
                    requests += it
                    replies[requests.size - 1]
                },
                { _, _ -> listOf(addWalk, findWalk) },
                { _, call, _ -> Ran.Done(json(found), next = listOf(changeWalk, remove), finished = setOf(call.tool)) },
                DateFinder({ LocalDate.of(2025, 3, 12) }),
            ).answer(said)
            return requests.last().tools.map { it.name }.toSet()
        }
        assertEquals(setOf("walks/add-walk", "walks/change-walk"), offered("The 5 km walk was 6 in the end"))
        assertTrue("walks/delete-walk" in offered("Please delete the walk"))
    }

    @Test fun `pushed to change something, adding the same thing again is no change`() = runTest {
        val talks = ModelReply("Your walk of 5 km is saved.", emptyList())
        val again = ModelReply("", listOf(add("km" to "5")))
        val outcome = finding(search, talks, again, toSix).answer("The 5 km walk was 6 in the end, not 5")
        assertEquals(toSix.calls.single(), ran.last())
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals(JsonPrimitive("w1"), requests.last().about)
    }

    @Test fun `the model gets the number of the item that is probably meant`() {
        val talk = listOf(Turn.Person("It was 6"), Turn.Used(Call("walks/find-walk", json("{}")), json(found)))
        val request = ModelRequest(talk, listOf(changeWalk), emptyList(), "Do it.", about = JsonPrimitive("w1"))
        assertEquals("Do it. It is probably _item 1.", ItemNumbers(talk).forModel(request).correction)
        assertEquals("Do it.", ItemNumbers(talk).forModel(request.copy(about = JsonPrimitive("other"))).correction)
    }

    @Test fun `saved items are looked up before a question that came from thinking`() = runTest {
        val looked = Looked(search.calls.single(), Ran.Done(json(found), next = listOf(changeWalk)))
        // Nobody said 9, so this quick answer can't be used.
        val add = ModelReply("", listOf(add("km" to "9")))
        val outcome =
            finding(add, ModelReply("Which walk?", emptyList()), toSix, toSix, asked = looked).answer(
                "It was 6 km in the end",
            )
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals(listOf(toSix.calls.single()), ran)
    }

    @Test fun `words end the request and run nothing`() = runTest {
        val outcome = agent(ModelReply("Nice!", emptyList())).answer("What a day")
        assertEquals(Ending.WORDS, outcome.ending)
        assertEquals("Nice!", outcome.text)
        assertTrue(ran.isEmpty())
    }

    @Test fun `a change ends the request without the model's words`() = runTest {
        val outcome = agent(ModelReply("Saved it in Notes!", listOf(add("km" to "5")))).answer("Walked 5 km")
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals("Saved.", outcome.text)
        assertEquals(1, outcome.rounds)
    }

    @Test fun `a wrong call never runs, and the model hears why without seeing it again`() = runTest {
        val outcome =
            agent(ModelReply("", listOf(add("km" to "9"))), ModelReply("", listOf(add("km" to "5")))).answer(
                "Walked 5 km",
            )
        assertEquals(listOf(add("km" to "5")), ran)
        assertEquals(1, outcome.refusals.size)
        assertNull(requests[0].correction)
        assertTrue("km" in requests[1].correction!!)
        assertTrue("9" !in requests[1].correction!!)
        assertEquals(listOf(Turn.Person("Walked 5 km")), requests[1].talk)
    }

    @Test fun `after one correction it gives up and nothing is saved`() = runTest {
        val outcome =
            agent(ModelReply("", listOf(add("km" to "9"))), ModelReply("", listOf(add("km" to "9")))).answer(
                "Walked 5 km",
            )
        assertEquals(Ending.GAVE_UP, outcome.ending)
        assertEquals("I couldn't do that. Nothing was changed. Can you say it in another way?", outcome.text)
        assertTrue(ran.isEmpty())
    }

    @Test fun `one wrong call stops the good one beside it`() = runTest {
        agent(ModelReply("", listOf(add("km" to "5"), add("km" to "8"))), ModelReply("Which one?", emptyList())).answer(
            "Walked 5 km",
        )
        assertTrue(ran.isEmpty())
    }

    @Test fun `the same call twice in one answer runs once`() = runTest {
        agent(ModelReply("", listOf(add("km" to "5"), add("km" to "5")))).answer("Walked 5 km")
        assertEquals(1, ran.size)
    }

    @Test fun `an item is found, then changed`() = runTest {
        val outcome = agent(
            ModelReply("", listOf(Call("walks/find-walk", json("""{"km": 5}""")))),
            ModelReply("", listOf(Call("walks/change-walk", json("""{"_id": "w1", "_version": 2, "km": 6}""")))),
            result = """{"items": [{"_id": "w1", "_version": 2, "km": 5}]}""",
        ).answer("The 5 km walk was 6 km")
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals(2, ran.size)
        assertTrue(requests[1].talk.last() is Turn.Used)
    }

    @Test fun `what was saved is reported, even when the rest goes wrong`() = runTest {
        val search = Call("walks/find-walk", json("{}"))
        // Saved and searched, then a wrong call. There is no second try.
        val outcome =
            agent(ModelReply("", listOf(add("km" to "5"), search)), ModelReply("", listOf(add("km" to "9")))).answer(
                "Walked 5 km",
            )
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals("Saved. Something else you asked for didn't work.", outcome.text)
        assertEquals(listOf(add("km" to "5"), search), ran)
    }

    @Test fun `a refused call after a saved one is not tried again`() = runTest {
        val agent = Agent(
            model = {
                requests += it
                ModelReply("", listOf(add("km" to "5"), add("km" to "6")))
            },
            finder = { _, _ -> listOf(addWalk) },
            runner = { _, call, _ ->
                ran += call
                if (ran.size == 1) Ran.Done(json("{}"), words = "Added 5.") else Ran.Refused("Full.")
            },
            dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
            secondLook = SecondLook.NEVER,
        )
        val outcome = agent.answer("Walked 5 km and 6 km")
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals("Added 5. Something else you asked for didn't work.", outcome.text)
        assertEquals(listOf("Full."), outcome.refusals)
        assertEquals(1, requests.size)
    }

    @Test fun `it stops when the model asks for the same search again`() = runTest {
        val search = ModelReply("", listOf(Call("walks/find-walk", json("{}"))))
        val outcome = agent(search, search, search).answer("My walks?")
        assertEquals(Ending.STOPPED, outcome.ending)
        assertEquals(1, ran.size)
    }

    @Test fun `after the same search again it can still use the result`() = runTest {
        val search = ModelReply("", listOf(Call("walks/find-walk", json("{}"))))
        val outcome = agent(search, search, ModelReply("Two walks.", emptyList())).answer("My walks?")
        assertEquals("Two walks.", outcome.text)
        assertEquals(1, ran.size)
    }

    @Test fun `thinking aloud about tools never reaches the person`() = runTest {
        val outcome =
            agent(
                ModelReply("I should use walks__add-walk with", emptyList()),
                ModelReply("", listOf(add("km" to "5"))),
            ).answer("Walked 5 km")
        assertEquals(Ending.CHANGED, outcome.ending)
        requests.clear()
        ran.clear()
        val aloud = ModelReply("Maybe walks/add-walk?", emptyList())
        val gaveUp = agent(aloud, aloud).answer("Walked 5 km")
        assertTrue(gaveUp.text, gaveUp.text.startsWith("I couldn't do that."))
        assertEquals(Ending.GAVE_UP, gaveUp.ending)
    }

    @Test fun `it is asked for the rest of a sentence with two parts, once`() = runTest {
        val change = ModelReply("", listOf(Call("walks/find-walk", json("{}"))))
        val said = "Walked 5 km today. And how far was the last one?"
        val outcome =
            agent(ModelReply("", listOf(add("km" to "5"))), change, ModelReply("Done.", emptyList())).answer(said)
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals(listOf("walks/add-walk", "walks/find-walk"), ran.map { it.tool })
        assertTrue("note" in (requests[1].talk.last() as Turn.Used).result!!)
        assertTrue("note" !in outcome.ran.first().result!!)
    }

    @Test fun `the rest of a sentence never adds with the same tool again`() = runTest {
        val outcome =
            agent(
                ModelReply("", listOf(add("km" to "5"))),
                ModelReply("", listOf(add("km" to "5", "note" to "\"nice\""))),
            ).answer("Walked 5 km today and it was nice")
        assertEquals("Saved.", outcome.text)
        assertEquals(1, ran.size)
    }

    @Test fun `an empty answer is not shown to the person`() = runTest {
        val outcome = agent(ModelReply(" ", emptyList()), ModelReply("Which one?", emptyList())).answer("Change it")
        assertEquals("Which one?", outcome.text)
    }

    @Test fun `when it repeats a finished search, it gets the result as a note and no searches`() = runTest {
        val search = ModelReply("", listOf(Call("walks/find-walk", json("{}"))))
        val replies = listOf(search, search, ModelReply("", listOf(add("km" to "5"))))
        val agent = Agent(
            model = {
                requests += it
                replies[requests.size - 1]
            },
            finder = { _, _ -> listOf(addWalk, findWalk) },
            runner = { _, call, _ ->
                ran += call
                Ran.Done(json("{}"), finished = setOf("walks/find-walk"))
            },
            dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
        )
        assertEquals(Ending.CHANGED, agent.answer("Walked 5 km").ending)
        assertEquals(listOf(false, false, true), requests.map { it.asNotes })
        assertEquals(listOf("walks/add-walk"), requests.last().tools.map { it.name })
        assertFalse(requests.last().think)
        assertEquals(2, ran.size)
    }

    @Test fun `after an empty search code says so when the model can't`() = runTest {
        val blank = ModelReply("", emptyList())
        val outcome =
            agent(
                ModelReply("", listOf(Call("walks/find-walk", json("{}")))),
                blank,
                blank,
                result = """{"found": 0}""",
            ).answer("Delete the hill walk")
        assertEquals(Ending.WORDS, outcome.ending)
        assertEquals("I couldn't find that. Nothing was changed.", outcome.text)
    }

    @Test fun `when the model gives up, code names the closest thing that was found`() = runTest {
        val blank = ModelReply("", emptyList())
        suspend fun ends(said: String, result: String) = requests.clear().let {
            agent(ModelReply("", listOf(Call("walks/find-walk", json("{}")))), blank, blank, result = result).answer(
                said,
            ).text
        }
        val item = """"items": [{"_id": "a", "_version": 1, "place": "Lake", "km": 5}]"""
        assertEquals(
            "I couldn't find exactly that. The closest I found is “Lake, 5”. Nothing was changed.",
            ends("Delete the lake parcel", """{"note": "close", $item}"""),
        )
        assertEquals("I couldn't find that. Nothing was changed.", ends("Delete the hill walk", "{$item}"))
        // It is there, so code doesn't say that it isn't.
        assertTrue(ends("Delete the lake walk", "{$item}").startsWith("I couldn't do that."))
    }

    @Test fun `a claim that something was saved is no answer when nothing was`() = runTest {
        val claim = ModelReply("Done, I added 5 km.", emptyList())
        assertEquals(
            Ending.CHANGED,
            agent(claim, ModelReply("", listOf(add("km" to "5")))).answer("Walked 5 km").ending,
        )
        requests.clear()
        ran.clear()
        val outcome = agent(claim, claim).answer("Walked 5 km")
        assertEquals("I couldn't do that. Nothing was changed. Can you say it in another way?", outcome.text)
        requests.clear()
        assertEquals(
            "Yes, it has been saved.",
            agent(ModelReply("Yes, it has been saved.", emptyList())).answer("Is the walk saved?").text,
        )
    }

    @Test fun `after a save the person still gets the question about the rest`() = runTest {
        val ask =
            Check { call, _ -> if (call.tool == "walks/find-walk") Checked.Ask("Which one?") else Checked.Fine(call) }
        val replies =
            listOf(
                ModelReply("", listOf(add("km" to "5"))),
                ModelReply("", listOf(Call("walks/find-walk", json("{}")))),
            )
        val outcome = Agent(
            model = {
                requests += it
                replies[requests.size - 1]
            },
            finder = { _, _ -> listOf(addWalk, findWalk) },
            runner = { _, call, _ ->
                ran += call
                Ran.Done(json("{}"))
            },
            dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
            checks = listOf(ask),
            secondLook = SecondLook.NEVER,
        ).answer("Walked 5 km and delete the old one")
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals("Saved. Which one?", outcome.text)
    }

    @Test fun `what was saved is reported when the model fails afterwards`() = runTest {
        val outcome = Agent(
            model = {
                requests += it
                if (requests.size == 1) ModelReply("", listOf(add("km" to "5"))) else error("Out of memory")
            },
            finder = { _, _ -> listOf(addWalk) },
            runner = { _, call, _ ->
                ran += call
                Ran.Done(json("{}"))
            },
            dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
            secondLook = SecondLook.NEVER,
        ).answer("Walked 5 km and yesterday 9")
        assertEquals(Ending.CHANGED, outcome.ending)
        assertEquals("Saved. Something else you asked for didn't work.", outcome.text)
    }

    private val trip =
        AgentTool(
            "trips/add-trip",
            "Trips",
            "",
            json(
                """{"properties": {"place": {"type": "string"}, "by_night": {"type": "boolean"},
        "with": {"type": "array", "items": {"type": "string"}}}, "required": ["place"]}""",
            ),
            true,
        )

    private suspend fun trip(said: String, vararg values: String) = requests.clear().let {
        ran.clear()
        Agent(
            model = {
                requests += it
                ModelReply("", listOf(Call(trip.name, json(values[requests.size - 1]))))
            },
            finder = { _, _ -> listOf(trip) },
            runner = { _, call, _ ->
                ran += call
                Ran.Done(json("{}"))
            },
            dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
            secondLook = SecondLook.NEVER,
        ).answer(said)
        ran.single().values
    }

    @Test fun `what the person said and the model forgot is filled in`() = runTest {
        assertEquals(
            json("""{"place": "Kelp Bay", "with": ["Amir"]}"""),
            trip(
                "For Trips: Amir and I went to Kelp Bay last Sunday",
                """{"place": "Kelp Bay"}""",
                """{"place": "the bay", "with": ["Amir"]}""",
            ),
        )
        assertTrue("Amir" in requests[1].correction!!)
        assertEquals(
            json("""{"place": "Old Mill", "by_night": true}"""),
            trip(
                "Add to Trips: went to the Old Mill at night",
                """{"place": "Old Mill"}""",
                """{"place": "Old Mill", "by_night": true}""",
            ),
        )
    }

    @Test fun `nothing is made up when it looks again, and it doesn't look again for nothing`() = runTest {
        val alone = json("""{"place": "Kelp Bay"}""")
        assertEquals(
            alone,
            trip(
                "Trips: went to Kelp Bay with Amir",
                """{"place": "Kelp Bay"}""",
                """{"place": "Kelp Bay", "with": ["Bea"]}""",
            ),
        )
        assertEquals(alone, trip("Went to Kelp Bay on Sunday, add it to Trips", """{"place": "Kelp Bay"}"""))
        assertEquals(1, requests.size)
    }

    @Test fun `a change of a shown item under another name still reaches it, and a delete doesn't`() = runTest {
        val shown = Turn.Used(Call("walks/find-hike", json("{}")), json("""{"items": [{"_id": "w1", "km": 5}]}"""))
        fun known(tool: String) = Checks.knownTool.check(
            Call(tool, json("""{"_id": "w1", "km": 6}""")),
            Situation(
                "It was 6",
                listOf(Turn.Person("It was 6"), shown),
                listOf(addWalk, findWalk, changeWalk),
                emptyList(),
            ),
        )
        assertEquals("walks/change-walk", (known("walks/change-hike") as Checked.Fine).call.tool)
        assertTrue(known("walks/delete-hike") is Checked.Wrong)
        assertTrue(known("runs/change-hike") is Checked.Wrong)
    }

    @Test fun `it stops at the limit of rounds`() = runTest {
        val searches = (1..6).map { ModelReply("", listOf(Call("walks/find-walk", json("""{"km": $it}""")))) }
        val outcome = agent(*searches.toTypedArray()).answer("Walks of 1, 2, 3, 4, 5 or 6 km?")
        assertEquals(Ending.STOPPED, outcome.ending)
        assertEquals(6, outcome.rounds)
    }

    @Test fun `it thinks before a change, and the quick answer never runs`() = runTest {
        val outcome =
            agent(ModelReply("", listOf(add("km" to "5"))), ModelReply("Nice!", emptyList()), think = true).answer(
                "If only I had walked 5 km",
            )
        assertEquals(Ending.WORDS, outcome.ending)
        assertEquals(listOf(false, true), requests.map { it.think })
        assertTrue(ran.isEmpty())
    }

    @Test fun `a good quick answer counts when thinking ends in half a call or a needless question`() = runTest {
        val replies = listOf(ModelReply("", listOf(Call("", json("{}")))), ModelReply("Shall I save it?", emptyList()))
        for (second in replies) {
            requests.clear()
            ran.clear()
            assertEquals(
                Ending.CHANGED,
                agent(ModelReply("", listOf(add("km" to "5"))), second, think = true).answer("Walked 5 km").ending,
            )
            assertEquals(listOf(add("km" to "5")), ran)
        }
    }

    @Test fun `a question before a change of something saved reaches the person`() = runTest {
        val change = Call("walks/change-walk", json("""{"_id": "a", "_version": 1, "km": 5}"""))
        val found = """{"items": [{"_id": "a", "_version": 1, "km": 4}]}"""
        val outcome = agent(
            ModelReply("", listOf(Call("walks/find-walk", json("{}")))),
            ModelReply("", listOf(change)),
            ModelReply("Which walk?", emptyList()),
            result = found,
            think = true,
        ).answer("Make it 5 km")
        assertEquals("Which walk?", outcome.text)
        assertEquals(1, ran.size)
    }

    @Test fun `a wrong quick answer doesn't come back`() = runTest {
        val outcome =
            agent(ModelReply("", listOf(add("km" to "9"))), ModelReply("How far?", emptyList()), think = true).answer(
                "Went for a walk",
            )
        assertEquals("How far?", outcome.text)
        assertTrue(ran.isEmpty())
    }

    @Test fun `by itself it thinks only when code sees a doubt`() = runTest {
        val good = ModelReply("", listOf(add("km" to "5")))
        fun agent(vararg replies: ModelReply, similar: Looked? = null) = Agent(
            model = {
                requests += it
                replies[requests.size - 1]
            },
            finder = { _, _ -> listOf(addWalk, findWalk, changeWalk) },
            runner = object : ToolRunner {
                override suspend fun run(requestId: String, call: Call, situation: Situation): Ran {
                    ran += call
                    return Ran.Done(json("{}"))
                }
                override suspend fun lookBefore(call: Call, situation: Situation) =
                    similar.takeIf { requests.size == 1 }
            },
            dates = DateFinder({ LocalDate.of(2025, 3, 12) }),
        )
        agent(good).answer("Walked 5 km")
        assertEquals(listOf(false), requests.map { it.think })
        requests.clear()
        // Nobody said 9.
        agent(ModelReply("", listOf(add("km" to "9"))), good).answer("Walked 5 km")
        assertEquals(listOf(false, true), requests.map { it.think })
        requests.clear()
        agent(good, good, good, similar = Looked(search.calls.single(), Ran.Done(json(found)))).answer("Walked 5 km")
        assertEquals(listOf(false, false, true), requests.map { it.think })
        assertEquals(List(3) { good.calls.single() }, ran)
    }

    @Test fun `it doesn't think for a search or for words`() = runTest {
        agent(
            ModelReply("", listOf(Call("walks/find-walk", json("{}")))),
            ModelReply("None.", emptyList()),
            think = true,
        ).answer("My walks?")
        assertEquals(listOf(false, false), requests.map { it.think })
    }

    @Test fun `a correction after thinking thinks again`() = runTest {
        val wrong = ModelReply("", listOf(add("km" to "9")))
        agent(wrong, wrong, ModelReply("", listOf(add("km" to "5"))), think = true).answer("Walked 5 km")
        assertEquals(listOf(false, true, true), requests.map { it.think })
        assertEquals(listOf(add("km" to "5")), ran)
    }

    @Test fun `the model gets the days already worked out`() = runTest {
        agent(ModelReply("ok", emptyList())).answer("I walked on Sunday")
        assertEquals(
            listOf("\"Sunday\" is 2025-03-09 if it is over, or 2025-03-16 if it is still to come."),
            requests[0].facts,
        )
    }
}

internal fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

internal fun add(vararg values: Pair<String, String>) = Call(
    "walks/add-walk",
    json(values.joinToString(prefix = "{", postfix = "}") { (name, value) -> "\"$name\": $value" }),
)

private const val FIELDS = """
    "km": {"type": "number"}, "day": {"type": "string", "format": "date"}, "minutes": {"type": "integer"},
    "mood": {"type": "string", "enum": ["Good", "Bad"]}, "alone": {"type": "boolean"}, "note": {"type": "string"}"""

internal val addWalk =
    AgentTool(
        "walks/add-walk",
        "Walk Log",
        "Saves a walk.",
        json("""{"properties": {$FIELDS}, "required": ["km"]}"""),
        true,
    )
internal val findWalk =
    AgentTool("walks/find-walk", "Walk Log", "Finds walks.", json("""{"properties": {$FIELDS}}"""), false)
internal val changeWalk = AgentTool(
    "walks/change-walk",
    "Walk Log",
    "Changes a walk.",
    json(
        """{"properties": {"_id": {"type": "string"}, "_version": {"type": "integer"}, $FIELDS}, "required": ["_id", "_version"]}""",
    ),
    true,
)
