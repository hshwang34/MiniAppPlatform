package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.DoorAnswer
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken
import dev.miniapp.studio.connection.ScriptedBuilder
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout

class PairingTest {
    @get:Rule
    val folder = TemporaryFolder()

    @get:Rule
    val limit: Timeout = Timeout.seconds(10)

    private val door by lazy { FakeDoor(ScriptedBuilder(folder.root, { null })) }
    private val tokens = FakeTokens()

    private fun pairing() = Pairing(door, tokens)

    private suspend fun Pairing.reach(step: PairingStep) = state.first { it?.step == step }!!

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    @Test
    fun `a right code is kept, and used from then on`() = test {
        val pairing = pairing()
        assertFalse(pairing.reach(PairingStep.NOT_PAIRED).isUsable)
        pairing.enter(" first-ok\n")
        assertTrue(pairing.reach(PairingStep.PAIRED).isUsable)
        assertEquals(known("first-ok"), tokens.kept)
        pairing.connection.status()

        val later = pairing()
        assertTrue(later.reach(PairingStep.PAIRED).isUsable)
        later.connection.status()
    }

    @Test
    fun `a typing mistake contacts nothing`() = test {
        val pairing = pairing()
        pairing.enter("first-oj")
        assertFalse(pairing.reach(PairingStep.TYPO).hasToken)
        assertEquals(0, door.checks)
        pairing.forgetMistake()
        pairing.reach(PairingStep.NOT_PAIRED)
    }

    @Test
    fun `a code that wasn't proved is not kept`() = test {
        val pairing = pairing()
        pairing.enter("other-ok")
        assertFalse(pairing.reach(PairingStep.WRONG_CODE).hasToken)
        for ((answer, step) in listOf(
            DoorAnswer.NotFound to PairingStep.NOT_FOUND,
            DoorAnswer.SomethingElse to PairingStep.SOMETHING_ELSE,
        )) {
            door.instead = answer
            pairing.enter("first-ok")
            assertFalse(pairing.reach(step).isUsable)
        }
        assertNull(tokens.kept)
        assertThrows(BuilderProblem.NotPaired::class.java) { runBlocking { pairing.connection.status() } }
    }

    @Test
    fun `a new code on the computer asks for it, and keeps the old one until then`() = test {
        tokens.kept = known("first-ok")
        val pairing = pairing()
        pairing.reach(PairingStep.PAIRED)
        door.code = "second-ok"
        pairing.check()
        val state = pairing.reach(PairingStep.NEW_CODE)
        assertTrue(state.hasToken)
        assertFalse(state.isUsable)
        assertEquals(known("first-ok"), tokens.kept)

        // A wrong try, and then an unreachable computer, still leave room for the right code.
        pairing.enter("third-ok")
        assertTrue(pairing.reach(PairingStep.WRONG_CODE).needsCode)
        door.instead = DoorAnswer.NotFound
        pairing.enter("second-ok")
        assertTrue(pairing.reach(PairingStep.NOT_FOUND).needsCode)
        door.instead = null
        pairing.forgetMistake()
        pairing.reach(PairingStep.NEW_CODE)

        pairing.enter("second-ok")
        pairing.reach(PairingStep.PAIRED)
        assertEquals(known("second-ok"), tokens.kept)
    }

    @Test
    fun `the right computer goes on after something else answered in its place`() = test {
        tokens.kept = known("first-ok")
        val pairing = pairing()
        pairing.reach(PairingStep.PAIRED)
        door.instead = DoorAnswer.OtherCode
        pairing.check()
        assertTrue(pairing.reach(PairingStep.NEW_CODE).needsCode)
        door.instead = null
        while (pairing.state.value?.step != PairingStep.PAIRED) {
            pairing.check()
            delay(1)
        }
        assertEquals(known("first-ok"), tokens.kept)
    }

    @Test
    fun `a computer that is off doesn't unpair the phone`() = test {
        tokens.kept = known("first-ok")
        val pairing = pairing()
        pairing.reach(PairingStep.PAIRED)
        door.instead = DoorAnswer.NotFound
        pairing.check()
        assertTrue(pairing.reach(PairingStep.NOT_FOUND).isUsable)
    }

    @Test
    fun `unpairing forgets the token, also during a check`() = test {
        tokens.kept = known("first-ok")
        val pairing = pairing()
        pairing.reach(PairingStep.PAIRED)
        door.answers.value = false
        pairing.check()
        pairing.reach(PairingStep.CHECKING)
        pairing.unpair()
        assertFalse(pairing.reach(PairingStep.NOT_PAIRED).hasToken)
        assertNull(tokens.kept)
        assertEquals(1, door.disconnects)
        assertThrows(BuilderProblem.NotPaired::class.java) { runBlocking { pairing.connection.status() } }
    }

    @Test
    fun `a code that can't be kept is not used`() = test {
        tokens.fails = true
        val pairing = pairing()
        pairing.enter("first-ok")
        assertFalse(pairing.reach(PairingStep.NOT_KEPT).hasToken)
        assertThrows(BuilderProblem.NotPaired::class.java) { runBlocking { pairing.connection.status() } }
    }

    @Test
    fun `unpairing says when the code could not be deleted`() = test {
        tokens.kept = known("first-ok")
        tokens.fails = true
        val pairing = pairing()
        pairing.reach(PairingStep.PAIRED)
        pairing.unpair()
        assertFalse(pairing.reach(PairingStep.NOT_FORGOTTEN).isUsable)
        assertThrows(BuilderProblem.NotPaired::class.java) { runBlocking { pairing.connection.status() } }
        tokens.fails = false
        pairing.unpair()
        pairing.reach(PairingStep.NOT_PAIRED)
        assertNull(tokens.kept)
    }

    @Test
    fun `a project stays with the builder that it was started with`() {
        assertTrue(ProjectStore.isDemo(ProjectStore.newKey(demo = true)))
        assertFalse(ProjectStore.isDemo(ProjectStore.newKey()))
        val pairing = pairing()
        val demo = ScriptedBuilder(folder.root, { null })
        val studio = Studio(folder.root, pairing, demo, NoInstaller)
        assertSame(demo, studio.connection(ProjectStore.newKey(demo = true)))
        assertSame(pairing.connection, studio.connection(ProjectStore.newKey()))
        // Never the demo in place of a computer.
        assertNull(Studio(folder.root, null, demo, NoInstaller).connection(ProjectStore.newKey()))
    }

    private object NoInstaller : AppInstaller {
        override suspend fun installed(packageId: String) = null
        override suspend fun install(app: FinishedApp) = InstallOutcome.Declined
        override suspend fun open(packageId: String) = false
    }

    @Test
    fun `a token never shows itself`() {
        assertFalse("${KnownBuilder(PairingToken("secret"), "print")}".contains("secret"))
    }
}
