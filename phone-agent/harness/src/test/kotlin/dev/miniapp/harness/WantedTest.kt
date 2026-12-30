package dev.miniapp.harness

import dev.miniapp.harness.Wanted.ADD
import dev.miniapp.harness.Wanted.CHANGE
import dev.miniapp.harness.Wanted.DELETE
import dev.miniapp.harness.Wanted.FIND
import org.junit.Assert.assertEquals
import org.junit.Test

class WantedTest {
    private fun wanted(said: String) = Wanted.of(said, listOf("Boat Log", "Add It Up"))

    @Test fun `what is asked for decides the tools`() {
        assertEquals(setOf(ADD), wanted("Add a boat to Boat Log: Heron"))
        assertEquals(setOf(CHANGE), wanted("Mark the Heron as sold in Boat Log"))
        assertEquals(setOf(DELETE), wanted("Delete the Heron from Boat Log"))
        assertEquals(setOf(FIND), wanted("Boat Log: which boats are sold?"))
        assertEquals(setOf(ADD, DELETE), wanted("Delete the Heron and add the Swift"))
    }

    @Test fun `a part of an item is a change, and a word in passing isn't an order`() {
        assertEquals(setOf(DELETE, CHANGE), wanted("Remove Tom from the regatta crew"))
        assertEquals(setOf(DELETE), wanted("Remove the Heron from my list"))
        for (said in listOf("I need to cancel the mooring", "Take the day off on Friday")) assertEquals(
            said,
            setOf(DELETE, ADD),
            wanted(said),
        )
        for (said in listOf("Remind me to take out the sails", "I didn't mean to delete the Heron")) assertEquals(
            said,
            setOf(ADD),
            wanted(said),
        )
        for (said in listOf("Should I delete the Heron?", "What happens if I delete the Heron?")) assertEquals(
            said,
            setOf(FIND),
            wanted(said),
        )
        assertEquals("Can you delete the Heron?", setOf(DELETE), wanted("Can you delete the Heron?"))
    }

    @Test fun `a question can come without a question word`() {
        for (said in listOf(
            "Give me my boats",
            "I want to see my boats",
            "Can you check if the Heron is sold?",
            "Remind me who sails the Heron",
            "Let me know which boats are sold",
            "Read me my boats",
            "Pull up the Heron",
            "Check whether the Heron is back",
        )) assertEquals(said, setOf(FIND), wanted(said))
    }

    @Test fun `a polite order is no question`() = assertEquals(
        setOf(CHANGE),
        wanted("Can you change the Heron to sold?"),
    )

    @Test fun `a short follow-up wants the same again`() {
        assertEquals(setOf(ADD, DELETE), Wanted.of("And the Swift too", emptyList(), "Delete the Heron"))
        assertEquals(
            "its own verb counts more",
            setOf(CHANGE),
            Wanted.of("Mark the Swift as sold", emptyList(), "Delete the Heron"),
        )
    }

    @Test fun `the name of an app asks for nothing`() = assertEquals(
        setOf(DELETE),
        wanted("Add It Up: delete the rent"),
    )

    @Test fun `news can be something new or something that changed`() {
        assertEquals(setOf(ADD), wanted("Boat Log: the Heron is sold"))
        assertEquals(listOf("add", "change"), ADD.verbs.toList())
        assertEquals(setOf(ADD), wanted("When I saw the Heron it was in the harbour"))
        assertEquals(setOf(FIND), wanted("When did I see the Heron"))
    }
}
