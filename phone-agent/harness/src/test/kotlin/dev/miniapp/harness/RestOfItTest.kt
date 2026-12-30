package dev.miniapp.harness

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestOfItTest {
    private val saved = Turn.Used(
        Call("walks/change-walk", json("""{"_id": "a", "km": 6}""")),
        json("""{"saved": [{"_id": "a", "_version": 2, "place": "Long Lake", "km": 6}]}"""),
    )
    private fun left(said: String) = RestOfIt.mayBeLeft(said, listOf(saved), listOf(changeWalk))

    @Test fun `a reason or a request in other words is nothing more to do`() {
        for (said in listOf(
            "The Long Lake walk was 6 km",
            "The Long Lake walk was 6 km. Could you change that in Walk Log?",
            "I mixed it up, sorry. Long Lake was 6 km!",
            "It was sunny and warm. Make Long Lake 6 km",
        )) assertFalse(said, left(said))
    }

    @Test fun `another thing may be`() {
        val milk =
            Turn.Used(
                Call("shop/add-item", json("""{"what": "milk"}""")),
                json("""{"saved": [{"_id": "a", "_version": 1, "what": "milk"}]}"""),
            )
        fun left(said: String) = RestOfIt.mayBeLeft(said, listOf(milk), emptyList())
        for (said in listOf(
            "Add milk and eggs",
            "Add an item: milk. And another: bread",
            "Add milk. Bread as well",
            "The milk is back and the butter too",
        )) assertTrue(said, left(said))
        for (said in listOf("Add milk", "Add milk and thanks")) assertFalse(said, left(said))
    }

    @Test fun `another name, number or order may be`() {
        for (said in listOf(
            "Long Lake was 6 km and Old Mill too",
            "Long Lake was 6 km. The other one was 9",
            "Long Lake was 6 km. How far was the first one?",
            "Long Lake was 6 km and delete the old one",
            "Long Lake was 6 km, and delete the muddy hill walk",
        ))
            assertTrue(said, left(said))
    }
}
