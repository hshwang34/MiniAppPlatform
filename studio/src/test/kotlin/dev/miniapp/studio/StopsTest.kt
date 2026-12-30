package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.StopReason
import dev.miniapp.studio.connection.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the person is told after each kind of stop, with the builder's own sentences. */
class StopsTest {
    private val usedUp =
        stop(
            StopReason.LIMIT,
            "This app has reached its limit of $20. Nothing more was made.",
            "The version you have now still works.",
        )

    private fun stop(reason: StopReason, text: String, stillWorks: String? = null) =
        BuilderEvent.Stopped(2, Step.STOPPED, reason, text, stillWorks)

    private fun after(vararg events: BuilderEvent) =
        events.fold(Project("key", serverId = "p_1")) { project, event -> project.receive(event) }

    @Test
    fun `a message goes on after everything but the app's own limit`() {
        for (reason in StopReason.entries - StopReason.INTERRUPTED) {
            val stopped = stop(reason, "I stopped at the $5 limit before the app was ready. Nothing was installed.")
            assertEquals("$reason", "Write a message to go on.", stopped.nextStep())
            assertFalse("$reason", after(stopped).isUsedUp)
        }
    }

    @Test
    fun `with something drawn, Finish goes on too`() {
        assertEquals(
            "Tap Finish, or write what to change.",
            stop(StopReason.LIMIT, "I stopped.").nextStep(canFinish = true),
        )
        assertFalse("not when nothing can go on", "Finish" in usedUp.nextStep(canFinish = true)!!)
        assertNull(stop(StopReason.INTERRUPTED, "Send a message to go on.").nextStep(canFinish = true))
    }

    @Test
    fun `an interruption already says how to go on`() = assertNull(
        stop(StopReason.INTERRUPTED, "The computer stopped before this was finished. Send a message to go on.")
            .nextStep(),
    )

    @Test
    fun `an app that has used up its limit asks for nothing more`() {
        assertTrue(after(usedUp).isUsedUp)
        assertFalse("message" in usedUp.nextStep()!!)
        assertFalse(
            "only the last thing counts",
            after(usedUp, BuilderEvent.Said(3, Step.DESIGNING, BuilderEvent.Speaker.AGENT, "Go on")).isUsedUp,
        )
        assertFalse("only a limit can be one", stop(StopReason.FAILED, usedUp.text).isForGood)
    }

    @Test
    fun `the installed app is named by the platform's name`() {
        assertEquals("My year on this phone keeps working.", usedUp.stillWorks(InstalledApp("a.b", "My year", 1)))
        assertEquals("The version you have now still works.", usedUp.stillWorks(null))
    }
}
