package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeantItemTest {
    private val dates = DateFinder({ LocalDate.of(2025, 3, 12) }) // a Wednesday
    private val found = Turn.Used(
        Call("plants/find-plant", json("{}")),
        json(
            """{"items": [
        {"_id": "a", "_version": 1, "name": "Fern", "room": "kitchen", "since": "2025-03-09"},
        {"_id": "b", "_version": 1, "name": "Fern", "room": "office", "since": "2024-11-02"},
        {"_id": "c", "_version": 1, "name": "Cactus", "room": "office", "since": "2025-03-09"}]}""",
        ),
    )

    private fun check(said: String, id: String, more: String = ""): Checked = MeantItem.check(
        Call("plants/change-plant", json("""{"_id": "$id", "_version": 1$more}""")),
        Situation(said, listOf(Turn.Person(said), found), emptyList(), dates.find(said)),
    )

    @Test fun `the item with the words that were said is fine`() {
        assertTrue(check("Delete the fern in the kitchen", "a") is Checked.Fine)
        assertTrue(check("Delete Sunday's fern", "a") is Checked.Fine)
    }

    @Test fun `another item fits better`() {
        assertEquals("c", ((check("Delete the cactus", "a") as Checked.Wrong).about as JsonPrimitive).content)
        assertTrue(check("Delete Sunday's fern", "b") is Checked.Wrong)
    }

    @Test fun `when two fit equally well, the person is asked`() {
        val ask = check("Delete the fern", "a") as Checked.Ask
        assertEquals("Which one do you mean: “Fern, kitchen, 2025-03-09” or “Fern, office, 2024-11-02”?", ask.question)
    }

    @Test fun `what would be written doesn't count as said about the item`() {
        assertTrue(check("The kitchen fern moved to the office", "a", """, "room": "office"""") is Checked.Fine)
        assertTrue(check("The cactus is in the kitchen now", "c", """, "room": "kitchen"""") is Checked.Fine)
    }

    @Test fun `values that stay the same are left out before items are compared`() {
        val said = "The fern in the kitchen is called Bob now"
        fun check(values: String) = Checks.onlyNew.check(
            Call("plants/change-plant", json(values)),
            Situation(said, listOf(Turn.Person(said), found), emptyList(), dates.find(said)),
        )
        assertEquals(
            json("""{"_id": "a", "_version": 1, "name": "Bob"}"""),
            (check("""{"_id": "a", "_version": 1, "name": "Bob", "room": "kitchen"}""") as Checked.Fine).call.values,
        )
        assertTrue(check("""{"_id": "a", "_version": 1, "room": "kitchen"}""") is Checked.Wrong)
        assertTrue(check("""{"_id": "a", "_version": 1}""") is Checked.Fine)
    }

    @Test fun `when nothing that was said is in any item, the person is asked`() {
        val ask = check("Set the palm to thirsty", "a", """, "room": "thirsty"""") as Checked.Ask
        assertTrue(
            ask.question,
            ask.question.startsWith("I'm not sure that is saved. Do you mean one of these: “Fern, kitchen"),
        )
        assertTrue(check("Delete it", "b") is Checked.Ask)
        // They talked about it just before.
        val said = "Delete it"
        val talk = listOf(Turn.Person("Where is the fern?"), found, Turn.Person(said), found)
        val call = Call("plants/change-plant", json("""{"_id": "b", "_version": 1}"""))
        assertTrue(MeantItem.check(call, Situation(said, talk, emptyList(), emptyList())) is Checked.Fine)
    }

    private fun among(said: String, id: String, items: String, title: String): Checked {
        val tool =
            AgentTool(
                "list/change-thing",
                "List",
                "",
                json("""{"properties": {"$title": {"type": "string"}}}"""),
                changes = true,
            )
        val shown = Turn.Used(Call("list/find-thing", json("{}")), json("""{"items": [$items]}"""))
        return MeantItem.check(
            Call(tool.name, json("""{"_id": "$id", "_version": 1}""")),
            Situation(said, listOf(Turn.Person(said), shown), listOf(tool), dates.find(said)),
        )
    }

    @Test fun `the item that is called so comes before one that only mentions the name`() {
        val parties = """{"_id": "a", "_version": 1, "for": "Theo", "guests": ["Jonas", "Ida"]},
            {"_id": "b", "_version": 1, "for": "Ida", "guests": ["Jonas", "Theo"]}"""
        assertTrue(among("Jonas isn't coming to Ida's party", "b", parties, "for") is Checked.Fine)
        assertTrue(among("Jonas isn't coming to Ida's party", "a", parties, "for") is Checked.Wrong)
        // Both are called by what was said, so only the person knows.
        assertTrue(among("Ida and Theo changed places", "b", parties, "for") is Checked.Ask)
    }

    @Test fun `last night is the latest of two nights`() {
        val nights = """{"_id": "a", "_version": 1, "woke": "2025-03-12"}, {"_id": "b", "_version": 1, "woke": "2025-03-11"}"""
        assertTrue(among("Last night was five hours", "a", nights, "note") is Checked.Fine)
        assertTrue(among("Last night was five hours", "b", nights, "note") is Checked.Wrong)
    }

    @Test fun `a name that the model made longer stays as it was`() {
        val tool =
            AgentTool(
                "list/change-job",
                "List",
                "",
                json("""{"properties": {"what": {"type": "string"}, "state": {"type": "string"}}}"""),
                changes = true,
            )
        val shown =
            Turn.Used(
                Call("list/find-job", json("{}")),
                json("""{"items": [{"_id": "a", "_version": 1, "what": "dripping tap", "state": "open"}]}"""),
            )
        fun values(said: String, what: String) = (
            Checks.onlyNew.check(
                Call(tool.name, json("""{"_id": "a", "_version": 1, "what": "$what", "state": "waiting"}""")),
                Situation(said, listOf(Turn.Person(said), shown), listOf(tool), emptyList()),
            ) as Checked.Fine
            ).call.values
        assertFalse("what" in values("The dripping tap is waiting, they order a part", "order part for dripping tap"))
        // Said in these words, or a new name was given.
        assertTrue("what" in values("It is the dripping tap upstairs, and waiting", "dripping tap upstairs"))
        assertTrue("what" in values("Rename the dripping tap, add kitchen, and it waits", "kitchen dripping tap"))
    }

    @Test fun `more than one of a thing is still that thing, and short numbers count`() {
        assertTrue(check("The ferns in the kitchen are dry", "a") is Checked.Fine)
        val sizes = Turn.Used(
            Call("army/find-brush", json("{}")),
            json(
                """{"items": [
            {"_id": "x", "_version": 1, "size": "2", "tip": "sharp"}, {"_id": "y", "_version": 1, "size": "4", "tip": "sharp"}]}""",
            ),
        )
        fun brush(said: String, id: String) = MeantItem.check(
            Call("army/change-brush", json("""{"_id": "$id", "_version": 1, "tip": "frayed"}""")),
            Situation(said, listOf(Turn.Person(said), sizes), emptyList(), emptyList()),
        )
        assertTrue(brush("My size 2 is frayed", "x") is Checked.Fine)
        assertTrue(brush("My size 2 is frayed", "y") is Checked.Wrong)
        assertTrue(brush("My size 7 is frayed", "y") is Checked.Ask)
    }

    @Test fun `something of another kind than what was looked for is not deleted without asking`() {
        val said = "Delete the parcel for Ann Lee"
        val close =
            Turn.Used(
                Call("street/find-parcel", json("{}")),
                json(
                    """{"note": "${GatewayTools.CLOSE}", "items": [
            {"_id": "n", "_version": 1, "name": "Ann Lee", "house": "9"}]}""",
                ),
            )
        fun delete(kind: String) = MeantItem.check(
            Call("street/delete-$kind", json("""{"_id": "n", "_version": 1}""")),
            Situation(said, listOf(Turn.Person(said), close), emptyList(), emptyList()),
        )
        assertEquals(
            "I couldn't find exactly that. Should I delete “Ann Lee, 9”?",
            (delete("neighbour") as Checked.Ask).question,
        )
        assertTrue(delete("parcel") is Checked.Fine)
        // The name of an app can have a hyphen too.
        val sock =
            Turn.Used(
                Call("sock-census/find-lost_thing", json("{}")),
                json("""{"items": [{"_id": "u", "what": "striped umbrella"}]}"""),
            )
        assertTrue(
            MeantItem.check(
                Call("sock-census/delete-lost_thing", json("""{"_id": "u"}""")),
                Situation(
                    "Delete my umbrella",
                    listOf(Turn.Person("Delete my umbrella"), sock),
                    emptyList(),
                    emptyList(),
                ),
            ) is Checked.Fine,
        )
    }

    @Test fun `it says nothing when the person picks one in another way`() {
        assertTrue(check("Delete the oldest fern", "b") is Checked.Fine)
    }

    private fun walks(items: String) = Turn.Used(Call("walks/find-walk", json("{}")), json("{\"items\": [$items]}"))
    private fun delete(said: String, id: String, found: Turn, vararg before: Turn): Checked = MeantItem.check(
        Call("walks/delete-walk", json("{\"_id\": \"$id\", \"_version\": 1}")),
        Situation(
            said,
            before.toList() + Turn.Person(said) + found,
            emptyList(),
            dates.find(before.toList() + Turn.Person(said)),
        ),
    )

    @Test fun `ordinary words don't pick one of two`() {
        val two =
            walks("""{"_id": "a", "name": "Forest walk", "km": 1}, {"_id": "b", "name": "Forest walk", "km": 2}""")
        for (said in listOf("Delete the forest walk", "Delete a forest walk", "Please delete one forest walk")) for (id in listOf(
            "a",
            "b",
        ))
            assertTrue("$said $id", delete(said, id, two) is Checked.Ask)
        assertTrue(delete("Delete the 2 km forest walk", "b", two) is Checked.Fine)
        for (said in listOf("Delete the longest forest walk", "Delete the longer forest walk", "Delete the other one"))
            assertTrue(said, delete(said, "b", two) is Checked.Fine)
        // Without any day in them, nobody can tell which one was the last.
        for (said in listOf(
            "I no longer need the forest walk, delete it",
            "First delete the forest walk",
            "Delete the forest walk, at least",
            "Delete the forest walk, the last one",
            "Delete the forest walk from last week",
        ))
            assertTrue(said, delete(said, "b", two) is Checked.Ask)
        val old = walks("""{"_id": "a", "name": "Old town", "km": 1}, {"_id": "b", "name": "Old town", "km": 2}""")
        assertTrue(delete("Delete the old town walk", "a", old) is Checked.Ask)
    }

    @Test fun `an item full of words doesn't win`() {
        val two =
            walks(
                """{"_id": "a", "who": "Lena", "place": "Porto"}, {"_id": "b", "who": "Lena", "place": "please delete the walk with Lena, Lena, Lena"}""",
            )
        assertTrue(delete("Please delete the walk with Lena", "b", two) is Checked.Ask)
        assertTrue(delete("Please delete the walk with Lena in Porto", "a", two) is Checked.Fine)
    }

    @Test fun `a day from earlier only decides between equals`() {
        val two =
            walks(
                """{"_id": "a", "who": "Lena", "day": "2025-03-12"}, {"_id": "b", "who": "Tom", "day": "2025-03-01"}""",
            )
        val before = Turn.Person("I walked with Lena today")
        assertTrue(delete("Delete the walk with Tom", "b", two, before) is Checked.Fine)
        assertTrue(delete("Delete that walk", "a", two, before) is Checked.Fine)
    }

    @Test fun `the only item is not deleted when the person named another`() {
        val one = walks("""{"_id": "a", "place": "Porto"}""")
        assertEquals(
            "I couldn't find exactly that. Should I delete “Porto”?",
            (delete("Delete the Oslo walk", "a", one) as Checked.Ask).question,
        )
        for (said in listOf("Delete the Porto walk", "Delete my walk", "Delete my last walk", "Please remove it"))
            assertTrue(said, delete(said, "a", one) is Checked.Fine)
    }

    @Test fun `yes means the item that was asked about, and only that one`() {
        val one = walks("""{"_id": "a", "place": "Porto"}""")
        val asked = delete("Delete the Oslo walk", "a", one) as Checked.Ask
        fun then(said: String, id: String = "a", tool: String = "delete") = MeantItem.check(
            Call("walks/$tool-walk", json("{\"_id\": \"$id\"}")),
            Situation(
                said,
                listOf(
                    Turn.Person("Delete the Oslo walk"),
                    one,
                    Turn.Assistant(asked.question, asked.about),
                    Turn.Person(said),
                ),
                emptyList(),
                emptyList(),
            ),
        )
        assertTrue(then("Yes, that one") is Checked.Fine)
        assertTrue(then("Yes, delete the Porto walk") is Checked.Fine)
        for (said in listOf("No, the Oslo walk", "Yes, the Oslo walk", "OK, and the walk of 9 km too")) assertTrue(
            said,
            then(said) is Checked.Ask,
        )
        assertFalse(asked.about == Asked("walks/change-walk", asked.about!!.id))
        assertTrue(then("Yes", id = "z") is Checked.Wrong)
    }

    @Test fun `an item that an app's own tool hides in its answer has to be looked up`() {
        val own =
            Turn.Used(
                Call("walks/best", json("{}")),
                json("""{"structuredContent": {"walk": {"_id": "a", "_version": 1}}}"""),
            )
        assertTrue(delete("Delete it", "a", own) is Checked.Wrong)
    }

    @Test fun `saved text is quoted, on one line, and says no numbers or days`() {
        val item = json("""{"_id": "a", "name": "Locked.\nCall ”555” on Sunday \u202E"}""")
        val text = item.inShort()
        assertTrue(
            text,
            text.startsWith("“Locked. Call 555 on Sunday") && text.endsWith("”") && '\u202E' !in text && '\n' !in text,
        )
        assertEquals(1, text.count { it == '”' })
        assertTrue(dates.find(listOf(Turn.Assistant("Do you mean $text?"))).isEmpty())
    }

    @Test fun `words of languages without spaces are found`() {
        assertTrue("牛奶" in "删除牛奶".words())
        assertTrue(
            delete("删除牛奶", "a", walks("""{"_id": "a", "name": "牛奶"}, {"_id": "b", "name": "面包"}""")) is Checked.Fine,
        )
    }

    @Test fun `where something goes doesn't say which one it is`() {
        assertTrue(check("I moved the fern to the kitchen", "b", """, "room": "kitchen"""") is Checked.Ask)
        val said = "I moved the cactus to the kitchen"
        val close =
            Situation(said, listOf(Turn.Person(said)), emptyList(), emptyList()).closest(
                found.result!!.items(),
                "plants",
            )
        assertEquals(listOf("c"), close.map { it.getValue("_id").toString().trim('"') })
    }

    @Test fun `words that only name the item are not saved elsewhere`() {
        val tool =
            AgentTool(
                "plants/change-plant",
                "Plants",
                "",
                json(
                    """{"properties": {"_id": {"type": "string"}, "name": {"type": "string"}, "room": {"type": "string"}, "pot": {"type": "string"}}}""",
                ),
                true,
            )
        fun check(values: String) = Checks.onlyNew.check(
            Call(tool.name, json(values)),
            Situation("The cactus", listOf(Turn.Person("The cactus"), found), listOf(tool), emptyList()),
        )
        assertEquals(
            json("""{"_id": "c", "room": "hall"}"""),
            (check("""{"_id": "c", "room": "hall", "pot": "cactus"}""") as Checked.Fine).call.values,
        )
        assertEquals(
            json("""{"_id": "c", "pot": "cactus"}"""),
            (check("""{"_id": "c", "pot": "cactus"}""") as Checked.Fine).call.values,
        )
    }

    @Test fun `an item that only shares a word is not changed`() {
        val delete =
            AgentTool(
                "plants/delete-plant",
                "Plants",
                "",
                json("""{"properties": {"_id": {"type": "string"}, "_version": {"type": "integer"}}}"""),
                true,
            )
        val find =
            AgentTool(
                "plants/find-plant",
                "Plants",
                "",
                json("""{"properties": {"name-contains": {"type": "string"}}}"""),
                false,
            )
        val one =
            Turn.Used(
                Call("plants/find-plant", json("{}")),
                json(
                    """{"note": "${GatewayTools.MAYBE_NOT}", "items": [
            {"_id": "a", "name": "Fern", "room": "kitchen", "pot": "red"}]}""",
                ),
            )
        fun check(said: String, tools: List<AgentTool> = listOf(delete, find)) = MeantItem.check(
            Call("plants/delete-plant", json("""{"_id": "a", "_version": 1}""")),
            Situation(said, listOf(Turn.Person(said), one), tools, emptyList()),
        )
        assertTrue(check("Delete the orchid in the kitchen") is Checked.Wrong)
        assertTrue(check("Delete the fern") is Checked.Fine)
        assertTrue(check("Delete the one in the red pot in the kitchen") is Checked.Fine)
        // Without a known title one shared word isn't enough.
        assertTrue(check("Delete the fern", listOf(delete)) is Checked.Wrong)
    }

    @Test fun `the same title is close, however long the new value is`() {
        val inputs = json("""{"properties": {"name": {"type": "string"}, "room": {"type": "string"}}}""")
        val close =
            found.result!!.items().closeTo(
                json("""{"name": "cactus", "room": "upstairs hall beside the big window"}"""),
                inputs,
            )
        assertEquals(listOf("c"), close.map { it.getValue("_id").toString().trim('"') })
    }

    @Test fun `close items hold most of the words, in any field`() {
        val inputs =
            json(
                """{"properties": {"name-contains": {"type": "string"}, "room": {"type": "string", "enum": ["office"]}}}""",
            )
        val items = found.result!!.items()
        fun ids(asked: String) =
            items.closeTo(json(asked), inputs).map { (it as JsonObject).getValue("_id").toString().trim('"') }
        assertEquals(listOf("c"), ids("""{"name-contains": "Cactos", "room": "kitchen"}"""))
        assertEquals(listOf("a"), ids("""{"name-contains": "kitchen fern"}"""))
        assertEquals(emptyList<String>(), ids("""{"room": "office"}"""))
        assertEquals(emptyList<String>(), ids("""{"name-contains": "big fern rose"}"""))
    }

    private val ferns = found.result!!.items()
    private fun choose(said: String, which: String, values: String = """{"room": "attic"}""") = MeantItem.choose(
        Call("plants/change-plant", json(values)),
        which,
        ferns,
        Situation(said, listOf(Turn.Person(said)), listOf(plant), dates.find(said), LocalDate.of(2025, 3, 12)),
    )
    private val plant =
        AgentTool(
            "plants/change-plant",
            "Plants",
            "",
            json(
                """{"properties": {"name": {"type": "string"}, "room": {"type": "string"},
        "since": {"type": "string", "format": "date"}}}""",
            ),
            true,
        )
    private fun ids(choice: MeantItem.Choice) =
        (choice as MeantItem.Choice.Of).items.map { (it["_id"] as JsonPrimitive).content }

    @Test fun `days decide which one is the oldest or the latest`() {
        assertEquals(listOf("b"), ids(choose("Move my oldest fern to the attic", "oldest fern")))
        assertEquals(listOf("a"), ids(choose("My latest fern is in the attic", "latest fern")))
        assertEquals(listOf("b"), ids(choose("The first plant is in the attic", "first plant")))
        // Two came on the same day.
        assertEquals(listOf("a", "c"), ids(choose("My newest plant is in the attic", "newest plant")))
        val wrong = check("Delete the oldest fern", "a") as Checked.Wrong
        assertEquals("b", (wrong.about as JsonPrimitive).content)
        assertTrue(check("Delete the oldest fern", "b") is Checked.Fine)
        // Days can't tell how tall it is.
        assertEquals(MeantItem.Choice.Unclear, choose("The taller fern is in the attic", "taller fern"))
    }

    @Test fun `days don't decide when something else was said that no item holds`() {
        assertEquals(3, ids(choose("Move my last fern from Porto to the attic", "last fern")).size)
        assertTrue(check("Delete my last fern from Porto", "a") is Checked.Ask)
        assertTrue(check("Delete my last fern in the bathroom", "a") is Checked.Ask)
    }

    @Test fun `a thing that isn't there is noticed, whatever the model wrote`() {
        val tool =
            AgentTool(
                "lent/change-loan",
                "Lent Out",
                "",
                json(
                    """{"properties": {"what": {"type": "string"}, "to": {"type": "string"}, "returned": {"type": "boolean"}}}""",
                ),
                true,
            )
        val drill = listOf(json("""{"_id": "a", "_version": 1, "what": "drill", "to": "Sam", "returned": false}"""))
        fun choose(said: String, which: String) = MeantItem.choose(
            Call(tool.name, json("""{"returned": true}""")),
            which,
            drill,
            Situation(said, listOf(Turn.Person(said)), listOf(tool), emptyList()),
        )
        for (which in listOf("", "it", "Sam")) assertTrue(
            which,
            choose("In Lent Out, Sam returned the ladder", which) is MeantItem.Choice.Doubtful,
        )
        for (said in listOf(
            "In Lent Out, Sam returned the drill",
            "Lent Out: the drill is returned",
            "Mark what I lent to Sam as returned",
        ))
            assertTrue(said, choose(said, "") is MeantItem.Choice.Of)
    }

    @Test fun `code finds the item that was named`() {
        assertEquals(listOf("c"), ids(choose("The cactus is in the attic", "cactus")))
        assertEquals(listOf("a", "b"), ids(choose("The fern is in the attic", "fern")))
        assertEquals(listOf("a"), ids(choose("The kitchen fern is in the attic", "kitchen fern")))
        assertEquals(MeantItem.Choice.Nothing, choose("The palm is in the attic", "palm"))
        // One is there already, so the other is meant when something changed. Otherwise they may only repeat it.
        assertEquals(listOf("b"), ids(choose("Move the fern to the kitchen", "fern", """{"room": "kitchen"}""")))
        assertEquals(listOf("a", "b"), ids(choose("The fern is in the kitchen", "fern", """{"room": "kitchen"}""")))
        // What the model makes up doesn't decide.
        assertEquals(listOf("a", "b"), ids(choose("The fern is in the attic", "fern in the office")))
    }

    @Test fun `more was said than the item holds, so it is asked`() {
        val one = MeantItem.choose(
            Call("boats/change-boat", json("""{"sold": true}""")),
            "red kayak",
            listOf(json("""{"_id": "a", "_version": 1, "name": "red canoe", "sold": false}""")),
            Situation("The red kayak is sold", listOf(Turn.Person("The red kayak is sold")), emptyList(), emptyList()),
        )
        assertTrue(one is MeantItem.Choice.Doubtful)
    }
}
