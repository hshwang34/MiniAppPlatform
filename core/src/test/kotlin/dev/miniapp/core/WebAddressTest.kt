package dev.miniapp.core

import org.junit.Assert.assertEquals
import org.junit.Test

class WebAddressTest {
    @Test
    fun `a long address needs no more room on the stack than a short one`() {
        val address = "https://data.example.org/v1/"
        val read = mutableListOf<Boolean>()
        val thread = Thread(null, {
            for (below in listOf(
                "a?q=" + "x".repeat(2000),
                "a?q=" + "%41".repeat(600),
                "a/".repeat(1000),
                "a/".repeat(1000) + "end",
            )) {
                read += webUrlBelow(address + below, listOf(address)) == address + below
            }
        }, "small stack", 192 * 1024)
        thread.start()
        thread.join()
        assertEquals(listOf(true, true, true, true), read)
    }
}
