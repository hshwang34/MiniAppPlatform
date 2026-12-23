package dev.miniapp.studio

import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PhotoDetailsTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun part(marker: Int, content: ByteArray) =
        bytes(0xff, marker, (content.size + 2) shr 8, (content.size + 2) and 0xff) + content

    private val start = bytes(0xff, 0xd8)
    private val end = bytes(0xff, 0xd9)
    private val format = part(0xe0, "JFIF".toByteArray())
    private val table = part(0xdb, bytes(1, 2, 3))

    /** Holds bytes that look like markers but are pixels. */
    private val pixels = part(0xda, bytes(1)) + bytes(5, 0xff, 0x00, 6, 0xff, 0xd3, 7)

    @Test
    fun `place, comments and hidden pictures go, and the picture stays`() {
        val place = part(0xe1, "Exif GPS 52.5 13.4".toByteArray())
        val profile = part(0xe2, "MPF".toByteArray())
        val comment = part(0xfe, "At home".toByteArray())
        // In a progressive picture, more parts come between the pixels.
        val whole = start + format + place + profile + table + pixels + comment + table + pixels + end
        assertArrayEquals(
            start + format + table + pixels + table + pixels + end,
            withoutDetails(whole + "a second picture".toByteArray()),
        )
    }

    @Test
    fun `a broken picture is refused`() {
        val whole = start + format + table + pixels + end
        for (length in 0 until whole.size) {
            assertThrows("$length", IOException::class.java) { withoutDetails(whole.copyOf(length)) }
        }
        assertThrows(IOException::class.java) { withoutDetails("not a picture".toByteArray()) }
        assertThrows(IOException::class.java) { withoutDetails(start + bytes(0xff, 0xe1, 0, 0) + end) }
    }
}
