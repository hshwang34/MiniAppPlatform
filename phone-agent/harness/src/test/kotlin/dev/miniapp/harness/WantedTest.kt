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

    @Test fun `a polite order is no question`() = assertEquals(setOf(CHANGE), wanted("Can you change the Heron to sold?"))

    @Test fun `a short follow-up wants the same again`() {
        assertEquals(setOf(ADD, DELETE), Wanted.of("And the Swift too", emptyList(), "Delete the Heron"))
        assertEquals("its own verb counts more", setOf(CHANGE), Wanted.of("Mark the Swift as sold", emptyList(), "Delete the Heron"))
    }

    @Test fun `the name of an app asks for nothing`() = assertEquals(setOf(DELETE), wanted("Add It Up: delete the rent"))

    @Test fun `news can be something new or something that changed`() {
        assertEquals(setOf(ADD), wanted("Boat Log: the Heron is sold"))
        assertEquals(listOf("add", "change"), ADD.verbs.toList())
        assertEquals(setOf(ADD), wanted("When I saw the Heron it was in the harbour"))
        assertEquals(setOf(FIND), wanted("When did I see the Heron"))
    }
}
