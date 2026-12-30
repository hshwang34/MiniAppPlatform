package dev.miniapp.harness

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectChangeTest {
    private val dinner =
        json("""{"_id": "a", "_version": 1, "day": "2025-03-12", "seats": 4, "guests": ["Ann", "Bo"]}""")
    private fun needs(said: String, values: String) =
        DirectChange.needsOldValue(Call("host/change-dinner", json(values)), dinner, said)

    @Test fun `a whole new value doesn't need the old one`() {
        assertFalse(needs("Set the seats of the dinner to 6", """{"seats": 6}"""))
        assertFalse(needs("Change the guests to Cy and Di", """{"guests": ["Cy", "Di"]}"""))
    }

    @Test fun `more text for a field that has some does`() {
        val fern = json("""{"_id": "a", "_version": 1, "name": "Fern", "notes": "water weekly"}""")
        fun needs(said: String) =
            DirectChange.needsOldValue(Call("plants/change-plant", json("""{"notes": "likes shade"}""")), fern, said)
        assertTrue(needs("Add 'likes shade' to the notes of the fern"))
        assertFalse(needs("Set the notes of the fern to 'likes shade'"))
    }

    @Test fun `a part of a value does`() {
        assertTrue(needs("Two more seats at the dinner", """{"seats": 2}"""))
        assertTrue(needs("Add Cy to the guests", """{"guests": ["Cy"]}"""))
        assertTrue(needs("Cy comes to the dinner as well", """{"guests": ["Cy"]}"""))
        assertTrue(needs("Take Ann off the guests", """{"guests": ["Bo"]}"""))
        // The model adds a name that nobody said.
        assertTrue(needs("Cy comes to the dinner", """{"guests": ["Ann", "Cy"]}"""))
    }
}
