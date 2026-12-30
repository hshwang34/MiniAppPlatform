package dev.miniapp.platform.ui.first

import dev.miniapp.screens.FirstState
import dev.miniapp.screens.FirstStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FirstLaunchBackTest {
    private fun back(step: FirstStep, added: Boolean = false) =
        FirstState(step, emptyList(), emptyList(), added = added).back()

    @Test
    fun everyStepLeadsOutInTheEnd() {
        for (step in FirstStep.entries) {
            val steps = generateSequence(step) { back(it) }.take(FirstStep.entries.size + 1).toList()
            assertEquals("$step ends at the beginning, where Android's own Back leaves", FirstStep.ARRIVE, steps.last())
        }
    }

    @Test
    fun anAnswerLeadsBackToTheGallery() {
        for (step in listOf(FirstStep.FITS, FirstStep.IDEA, FirstStep.GAP)) assertEquals(FirstStep.LOOK, back(step))
        assertEquals(FirstStep.ARRIVE, back(FirstStep.LOOK))
    }

    @Test
    fun theBeginningDoesntComeBackAfterAnAppWasAdded() = assertNull(back(FirstStep.LOOK, added = true))
}
