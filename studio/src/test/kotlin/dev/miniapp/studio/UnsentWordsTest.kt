package dev.miniapp.studio

import androidx.compose.foundation.text.input.TextFieldState
import org.junit.Assert.assertEquals
import org.junit.Test

class UnsentWordsTest {
    @Test
    fun `words typed before the unsent ones are read stay`() {
        val field = TextFieldState("Show the weather")
        field.putBack("")
        assertEquals("Show the weather", field.text.toString())
    }

    @Test
    fun `unsent words come back in front of newer ones`() {
        val field = TextFieldState(" and the wind")
        field.putBack("Show the weather")
        assertEquals("Show the weather and the wind", field.text.toString())
    }
}
