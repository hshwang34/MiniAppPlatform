package dev.miniapp.platform.install

import dev.miniapp.studio.door.UnfinishedApp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftOnHomeTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "draft.json") }

    @Test
    fun `the draft is still there after a restart, and goes when nothing is being made`() {
        val home = DraftOnHome(file)
        assertNull(home.app.value)
        home.tell("""{"key":"a-1","name":"Plant check"}""")
        assertEquals(UnfinishedApp("a-1", "Plant check"), DraftOnHome(file).app.value)
        home.tell(null)
        assertNull(home.app.value)
        assertFalse(file.exists())
    }

    @Test
    fun `a name from the online process can't hide anything or take over the tile`() {
        val home = DraftOnHome(file)
        home.tell("""{"key":"a-1","name":"Pay\u202Eme ${"x".repeat(200)}"}""")
        val name = home.app.value!!.name
        assertFalse(name.contains('\u202E'))
        assertEquals("Pay⟦U+202E⟧me", name.substringBefore(" "))
        assertEquals("Pay⟦U+202E⟧me ".length + 40 - "Pay.me ".length, name.length)
    }

    @Test
    fun `what can't be read is no draft`() {
        val home = DraftOnHome(file)
        for (told in listOf("{", "[]", "{}", """{"key":"../x","name":"A"}""", """{"key":"a-1","name":"  "}""")) {
            home.tell("""{"key":"a-1","name":"Plant check"}""")
            home.tell(told)
            assertNull(told, home.app.value)
        }
        file.writeText("half")
        assertNull(DraftOnHome(file).app.value)
    }
}
