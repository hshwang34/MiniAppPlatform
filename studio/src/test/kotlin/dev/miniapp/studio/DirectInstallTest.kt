package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the platform's question opens without a tap on Install, and when the card with its button waits instead. */
class DirectInstallTest {
    private val said = BuilderEvent.Said(1, Step.DESCRIBED, BuilderEvent.Speaker.PERSON, "My year")

    private fun preview(id: Int, version: Int = 1) = BuilderEvent.Preview(
        id, Step.PREVIEW, "Year", version, emptyList(), emptyList(), emptyList(), false, emptyList(),
    )

    private fun ready(id: Int, version: Int = 1) = BuilderEvent.Ready(
        id,
        Step.READY,
        "Year",
        "a.b",
        version,
        BuilderEvent.PackageFile("f_1", "a", 1, "00"),
        false,
    )

    private val approval = BuilderEvent.Answered(3, Step.APPROVED, 2, BuilderEvent.Preview.APPROVE)
    private val signing = BuilderEvent.Progress(4, Step.APPROVED, "Signing")

    /** As the phone keeps it once the person has tapped Approve on the preview with number 2. */
    private fun project(vararg events: BuilderEvent, approved: Set<Int> = setOf(2)) =
        events.fold(Project("key", serverId = "p_1")) { project, event -> project.receive(event) }.copy(
            approved = approved,
        )

    @Test
    fun `the app that was approved in the open chat goes straight to the platform, once`() {
        val direct = DirectInstall()
        direct.approved(preview(2))
        assertNull("nothing has arrived", direct.opens(project(said, preview(2)), inFront = true))
        assertNull("it is being signed", direct.opens(project(said, preview(2), approval, signing), inFront = true))
        val arrived = project(said, preview(2), approval, signing, ready(5))
        assertEquals(ready(5), direct.opens(arrived, inFront = true))
        assertNull("after Not now or a failure, the button is the way", direct.opens(arrived, inFront = true))
    }

    @Test
    fun `an app that nobody approved in this visit waits for the button`() {
        val arrived = project(said, preview(2), approval, ready(5))
        assertNull("the chat was opened again later", DirectInstall().opens(arrived, inFront = true))
    }

    @Test
    fun `nothing opens over another screen, and the app then waits for the button`() {
        val direct = DirectInstall()
        direct.approved(preview(2))
        val arrived = project(said, preview(2), approval, ready(5))
        assertNull(direct.opens(arrived, inFront = false))
        assertNull("not when the person comes back either", direct.opens(arrived, inFront = true))
    }

    @Test
    fun `only exactly what was approved opens`() {
        fun after(vararg events: BuilderEvent, approved: Set<Int> = setOf(2)) = DirectInstall().run {
            approved(preview(2))
            opens(project(said, preview(2), approval, *events, approved = approved), inFront = true)
        }
        assertNull("another version", after(ready(5, version = 2)))
        assertNull("this phone doesn't know of the approval", after(ready(5), approved = emptySet()))
        val stopped = BuilderEvent.Stopped(5, Step.STOPPED, text = "I stopped.")
        assertNull("a stop came first", after(stopped, ready(6)))
        assertNull("signing failed and the preview opened again", after(preview(5), ready(6), approved = setOf(2)))
        assertNull("an older app, with something newer after it", after(ready(5), said.copy(id = 6)))
    }

    /** As it is after Approve and the arrival of the app, in a chat that has installed nothing yet. */
    private val made = project(said, preview(2), approval, ready(5))

    @Test
    fun `an app that is already on the phone is said once and never asks to install or replace`() {
        val same = beforeInstall(made, ready(5), InstalledApp("a.b", "Year", 1), replace = false)
        assertTrue(same is InstallState.AlreadyThere && !same.newer)
        val newer = beforeInstall(made, ready(5), InstalledApp("a.b", "Year", 2), replace = false)
        assertTrue(newer is InstallState.AlreadyThere && newer.newer)
        // Saying yes to replacing it changes nothing. The second demo used to go round here, between Replace and Install.
        for (replace in listOf(false, true)) for (version in 1..2) {
            val state = beforeInstall(made, ready(5), InstalledApp("a.b", "Year", version), replace)
            assertTrue("$replace $version", state is InstallState.AlreadyThere)
        }
        // Also in the chat that installed it, when the phone has moved on.
        val own = made.copy(installed = InstalledApp("a.b", "Year", 1))
        assertTrue(
            beforeInstall(own, ready(5), InstalledApp("a.b", "Year", 1), replace = false) is InstallState.AlreadyThere,
        )
    }

    @Test
    fun `only an older app from somewhere else is asked about, once`() {
        val older = InstalledApp("a.b", "Year", 1)
        val next = project(said, preview(2, version = 2), approval, ready(5, version = 2))
        assertTrue(beforeInstall(next, ready(5, version = 2), older, replace = false) is InstallState.Replaces)
        assertNull("the person said yes", beforeInstall(next, ready(5, version = 2), older, replace = true))
        assertNull(
            "this chat installed it",
            beforeInstall(next.copy(installed = older), ready(5, version = 2), older, replace = false),
        )
        assertNull("nothing is there", beforeInstall(next, ready(5, version = 2), null, replace = false))
        val other = beforeInstall(next.copy(approved = emptySet()), ready(5, version = 2), null, replace = false)
        assertTrue("not what was approved", other is InstallState.Failed)
    }
}
