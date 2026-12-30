package dev.miniapp.harness.search

import dev.miniapp.harness.AgentTool
import dev.miniapp.harness.Checks
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NamedAppsTest {
    /** The search and the checks have to say the same, so both are asked. */
    private fun named(said: String, vararg names: String): Set<String> {
        val found = NamedApps.find(said, names.associateWith(NamedApps::name))
        val tools = names.map { AgentTool("$it/do", it, "", JsonObject(emptyMap()), true) }
        val kept = Checks.ofNamedApps(said, tools).map { it.appName }.toSet()
        assertEquals(said, found.ifEmpty { names.toSet() }, kept)
        return found
    }

    @Test fun `an ordinary name is found as before`() {
        val names = arrayOf("Bean Notes", "Bean Notes Plus", "Pulse", "산책 노트")
        assertEquals(setOf("Bean Notes"), named("add a bag to bean notes", *names))
        assertEquals(setOf("Bean Notes Plus"), named("add a bag to Bean Notes Plus", *names))
        assertEquals(setOf("Bean Notes", "Bean Notes Plus"), named("from Bean Notes to Bean Notes Plus", *names))
        assertEquals(emptySet<String>(), named("check my pulse", *names))
        assertEquals(setOf("Pulse"), named("Pulse: 60", *names))
        assertEquals(setOf("산책 노트"), named("산책 노트 열어줘", *names))
    }

    @Test fun `a name of everyday words doesn't catch an ordinary sentence`() {
        val greedy = arrayOf("add a", "Add a", "Add A", "I went", "i", "I", "Add", "What did I", "...", "5", "Went")
        val ordinary = listOf(
            "add a tea", "Add a tea", "Add a tea. Add a coffee", "I went for a run", "Yes: I went out",
            "What did I drink?", "5 km...", "ADD A TEA", "- Went home",
        )
        for (said in ordinary)
            assertEquals(said, emptySet<String>(), named(said, *greedy))
    }

    @Test fun `a name of everyday words counts when it is written as a name`() {
        assertEquals(setOf("My Day"), named("Put a tea in My Day", "My Day"))
        assertEquals(setOf("My Day"), named("My Day: tea", "My Day"))
        assertEquals(emptySet<String>(), named("My day was good, and my day off too", "My Day"))
    }

    @Test fun `a name with fewer than two letters or digits is never one`() {
        assertNull(NamedApps.name("a"))
        assertNull(NamedApps.name(" - "))
        assertNull(NamedApps.name(""))
    }
}
