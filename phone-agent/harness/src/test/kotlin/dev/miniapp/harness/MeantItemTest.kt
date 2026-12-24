package dev.miniapp.harness

import java.time.LocalDate
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeantItemTest {
    private val dates = DateFinder({ LocalDate.of(2025, 3, 12) }) // a Wednesday
    private val found = Turn.Used(Call("plants/find-plant", json("{}")), json("""{"items": [
        {"_id": "a", "_version": 1, "name": "Fern", "room": "kitchen", "since": "2025-03-09"},
        {"_id": "b", "_version": 1, "name": "Fern", "room": "office", "since": "2024-11-02"},
        {"_id": "c", "_version": 1, "name": "Cactus", "room": "office", "since": "2025-03-09"}]}"""))

    private fun check(said: String, id: String, more: String = ""): Checked = MeantItem.check(
        Call("plants/change-plant", json("""{"_id": "$id", "_version": 1$more}""")),
        Situation(said, listOf(Turn.Person(said), found), emptyList(), dates.find(said)),
    )

    @Test fun `the item with the words that were said is fine`() {
        assertTrue(check("Delete the fern in the kitchen", "a") is Checked.Fine)
        assertTrue(check("Delete Sunday's fern", "a") is Checked.Fine)
    }

    @Test fun `another item fits better`() {
        assertTrue(check("Delete the cactus", "a") is Checked.Wrong)
        assertTrue(check("Delete Sunday's fern", "b") is Checked.Wrong)
    }

    @Test fun `when two fit equally well, the person is asked`() {
        val ask = check("Delete the fern", "a") as Checked.Ask
        assertEquals("Which one do you mean: Fern, kitchen, 2025-03-09 or Fern, office, 2024-11-02?", ask.question)
    }

    @Test fun `what would be written doesn't count as said about the item`() {
        assertTrue(check("The kitchen fern moved to the office", "a", """, "room": "office"""") is Checked.Fine)
        assertTrue(check("The cactus is in the kitchen now", "c", """, "room": "kitchen"""") is Checked.Fine)
    }

    @Test fun `values that stay the same are left out before items are compared`() {
        val said = "The fern in the kitchen is called Bob now"
        fun check(values: String) = Checks.onlyNew.check(Call("plants/change-plant", json(values)),
            Situation(said, listOf(Turn.Person(said), found), emptyList(), dates.find(said)))
        assertEquals(json("""{"_id": "a", "_version": 1, "name": "Bob"}"""),
            (check("""{"_id": "a", "_version": 1, "name": "Bob", "room": "kitchen"}""") as Checked.Fine).call.values)
        assertTrue(check("""{"_id": "a", "_version": 1, "room": "kitchen"}""") is Checked.Wrong)
        assertTrue(check("""{"_id": "a", "_version": 1}""") is Checked.Fine)
    }

    @Test fun `when nothing that was said is in any item, the person is asked`() {
        val ask = check("Set the palm to thirsty", "a", """, "room": "thirsty"""") as Checked.Ask
        assertTrue(ask.question, ask.question.startsWith("I'm not sure that is saved. Do you mean one of these: Fern, kitchen"))
        assertTrue(check("Delete it", "b") is Checked.Ask)
        // They talked about it just before.
        val said = "Delete it"
        val talk = listOf(Turn.Person("Where is the fern?"), found, Turn.Person(said), found)
        val call = Call("plants/change-plant", json("""{"_id": "b", "_version": 1}"""))
        assertTrue(MeantItem.check(call, Situation(said, talk, emptyList(), emptyList())) is Checked.Fine)
    }

    @Test fun `more than one of a thing is still that thing, and short numbers count`() {
        assertTrue(check("The ferns in the kitchen are dry", "a") is Checked.Fine)
        val sizes = Turn.Used(Call("army/find-brush", json("{}")), json("""{"items": [
            {"_id": "x", "_version": 1, "size": "2", "tip": "sharp"}, {"_id": "y", "_version": 1, "size": "4", "tip": "sharp"}]}"""))
        fun brush(said: String, id: String) = MeantItem.check(Call("army/change-brush", json("""{"_id": "$id", "_version": 1, "tip": "frayed"}""")),
            Situation(said, listOf(Turn.Person(said), sizes), emptyList(), emptyList()))
        assertTrue(brush("My size 2 is frayed", "x") is Checked.Fine)
        assertTrue(brush("My size 2 is frayed", "y") is Checked.Wrong)
        assertTrue(brush("My size 7 is frayed", "y") is Checked.Ask)
    }

    @Test fun `something of another kind than what was looked for is not deleted without asking`() {
        val said = "Delete the parcel for Ann Lee"
        val close = Turn.Used(Call("street/find-parcel", json("{}")), json("""{"note": "${GatewayTools.CLOSE}", "items": [
            {"_id": "n", "_version": 1, "name": "Ann Lee", "house": "9"}]}"""))
        fun delete(kind: String) = MeantItem.check(Call("street/delete-$kind", json("""{"_id": "n", "_version": 1}""")),
            Situation(said, listOf(Turn.Person(said), close), emptyList(), emptyList()))
        assertEquals("I couldn't find exactly that. Do you mean Ann Lee, 9?", (delete("neighbour") as Checked.Ask).question)
        assertTrue(delete("parcel") is Checked.Fine)
    }

    @Test fun `it says nothing when the person picks one in another way`() {
        assertTrue(check("Delete the oldest fern", "b") is Checked.Fine)
    }

    @Test fun `where something goes doesn't say which one it is`() {
        assertTrue(check("I moved the fern to the kitchen", "b", """, "room": "kitchen"""") is Checked.Ask)
        val said = "I moved the cactus to the kitchen"
        val close = Situation(said, listOf(Turn.Person(said)), emptyList(), emptyList()).closest(found.result!!.items(), "plants")
        assertEquals(listOf("c"), close.map { it.getValue("_id").toString().trim('"') })
    }

    @Test fun `words that only name the item are not saved elsewhere`() {
        val tool = AgentTool("plants/change-plant", "Plants", "", json("""{"properties": {"_id": {"type": "string"}, "name": {"type": "string"}, "room": {"type": "string"}, "pot": {"type": "string"}}}"""), true)
        fun check(values: String) = Checks.onlyNew.check(Call(tool.name, json(values)), Situation("The cactus", listOf(Turn.Person("The cactus"), found), listOf(tool), emptyList()))
        assertEquals(json("""{"_id": "c", "room": "hall"}"""), (check("""{"_id": "c", "room": "hall", "pot": "cactus"}""") as Checked.Fine).call.values)
        assertEquals(json("""{"_id": "c", "pot": "cactus"}"""), (check("""{"_id": "c", "pot": "cactus"}""") as Checked.Fine).call.values)
    }

    @Test fun `an item that only shares a word is not changed`() {
        val delete = AgentTool("plants/delete-plant", "Plants", "", json("""{"properties": {"_id": {"type": "string"}, "_version": {"type": "integer"}}}"""), true)
        val find = AgentTool("plants/find-plant", "Plants", "", json("""{"properties": {"name-contains": {"type": "string"}}}"""), false)
        val one = Turn.Used(Call("plants/find-plant", json("{}")), json("""{"note": "${GatewayTools.MAYBE_NOT}", "items": [
            {"_id": "a", "name": "Fern", "room": "kitchen", "pot": "red"}]}"""))
        fun check(said: String, tools: List<AgentTool> = listOf(delete, find)) = MeantItem.check(
            Call("plants/delete-plant", json("""{"_id": "a", "_version": 1}""")), Situation(said, listOf(Turn.Person(said), one), tools, emptyList()))
        assertTrue(check("Delete the orchid in the kitchen") is Checked.Wrong)
        assertTrue(check("Delete the fern") is Checked.Fine)
        assertTrue(check("Delete the one in the red pot in the kitchen") is Checked.Fine)
        // Without a known title one shared word isn't enough.
        assertTrue(check("Delete the fern", listOf(delete)) is Checked.Wrong)
    }

    @Test fun `the same title is close, however long the new value is`() {
        val inputs = json("""{"properties": {"name": {"type": "string"}, "room": {"type": "string"}}}""")
        val close = found.result!!.items().closeTo(json("""{"name": "cactus", "room": "upstairs hall beside the big window"}"""), inputs)
        assertEquals(listOf("c"), close.map { it.getValue("_id").toString().trim('"') })
    }

    @Test fun `close items hold most of the words, in any field`() {
        val inputs = json("""{"properties": {"name-contains": {"type": "string"}, "room": {"type": "string", "enum": ["office"]}}}""")
        val items = found.result!!.items()
        fun ids(asked: String) = items.closeTo(json(asked), inputs).map { (it as JsonObject).getValue("_id").toString().trim('"') }
        assertEquals(listOf("c"), ids("""{"name-contains": "Cactos", "room": "kitchen"}"""))
        assertEquals(listOf("a"), ids("""{"name-contains": "kitchen fern"}"""))
        assertEquals(emptyList<String>(), ids("""{"room": "office"}"""))
        assertEquals(emptyList<String>(), ids("""{"name-contains": "big fern rose"}"""))
    }
}
