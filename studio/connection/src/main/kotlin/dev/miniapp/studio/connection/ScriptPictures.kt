package dev.miniapp.studio.connection

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

/** Draws the scripted builder's pictures, so that the repository needs no image files for them. */
internal object ScriptPictures {
    const val WIDTH = 206
    const val HEIGHT = 366

    private const val PAPER = 0xF7F8F8
    private const val PENCIL = 0x64BFE6
    private const val INK = 0x495156
    private val moods = intArrayOf(0xF2B632, 0x4FA98F, 0x8FA3AD, 0x5669B0, 0xC4553B)

    /** The square that stands for today in each drawing: x, y, width and height. */
    val todayInColumns = intArrayOf(13 + 11 * 15, 30 + 22 * 10, 12, 7)
    val todayInMonths = intArrayOf(14 + 2 * 62 + 4 * 9, 34 + 3 * 80 + 3 * 9, 7, 7)
    val todayInList = intArrayOf(14, 26, 28, 28)

    /**
     * A column for each month.
     *
     * @param change how far a prepared conversation has come: 1 marks today, 2 adds room, 3 makes the colors lighter.
     */
    fun columns(draft: Boolean, change: Int = 0) = draw {
        val less = if (change >= 2) 2 else 0
        for (month in 0 until 12) for (day in 0 until 31) {
            box(
                13 + month * 15,
                30 + day * 10,
                12 - less,
                7 - less,
                color(month * 31 + day, draft, change),
                outline = draft,
            )
        }
        if (change >= 1) ring(todayInColumns)
    }

    /** Twelve small months. */
    fun months(draft: Boolean, change: Int = 0) = draw {
        val less = if (change >= 2) 2 else 0
        for (month in 0 until 12) for (day in 0 until 30) {
            val x = 14 + month % 3 * 62 + day % 6 * 9
            val y = 34 + month / 3 * 80 + day / 6 * 9
            box(x, y, 7 - less, 7 - less, color(month * 31 + day, draft, change), outline = draft)
        }
        if (change >= 1) ring(todayInMonths)
    }

    /** One long list of days. */
    fun list(draft: Boolean, change: Int = 0) = draw {
        val less = if (change >= 2) 6 else 0
        for (day in 0 until 9) {
            box(14, 26 + day * 37, 28 - less, 28 - less, color(day, draft, change), outline = draft)
            box(52, 36 + day * 37, 130 - day % 3 * 24, 7, if (draft) PENCIL else INK, outline = false)
        }
        if (change >= 1) ring(todayInList)
    }

    /** Where the way back and the moods are on the screen of one day. */
    val back = intArrayOf(12, 14, 26, 26)
    val choices = intArrayOf(14, 250, 178, 30)

    /** One day, with five moods to choose from. */
    fun day() = draw {
        box(back[0], back[1], back[2], back[3], INK, outline = true)
        box(back[0] + 7, back[1] + 12, 12, 2, INK, outline = false)
        box(53, 70, 100, 100, moods[1], outline = false)
        box(68, 190, 70, 8, INK, outline = false)
        for (mood in moods.indices) box(14 + mood * 37, 250, 30, 30, moods[mood], outline = false)
    }

    private fun color(day: Int, draft: Boolean, change: Int): Int {
        if (draft) return PENCIL
        val color = moods[day * 7 % 11 % moods.size]
        if (change < 3) return color
        // Halfway to the paper.
        return (color shr 1 and 0x7F7F7F) + (PAPER shr 1 and 0x7F7F7F)
    }

    private class Canvas {
        val pixels = IntArray(WIDTH * HEIGHT) { PAPER }

        fun box(x: Int, y: Int, width: Int, height: Int, color: Int, outline: Boolean) {
            for (row in y until y + height) for (column in x until x + width) {
                val edge = row == y || row == y + height - 1 || column == x || column == x + width - 1
                if (edge || !outline) pixels[row * WIDTH + column] = color
            }
        }

        /** Two lines around a place. */
        fun ring(at: IntArray) {
            for (away in 1..2) box(at[0] - away, at[1] - away, at[2] + 2 * away, at[3] + 2 * away, INK, outline = true)
        }
    }

    private fun draw(block: Canvas.() -> Unit): ByteArray {
        val pixels = Canvas().apply(block).pixels
        val rows = ByteArrayOutputStream()
        val deflater = Deflater()
        DataOutputStream(DeflaterOutputStream(rows, deflater)).use { out ->
            for (y in 0 until HEIGHT) {
                out.writeByte(0) // No filter.
                for (x in 0 until WIDTH) {
                    val color = pixels[y * WIDTH + x]
                    out.writeByte(color shr 16)
                    out.writeShort(color)
                }
            }
        }
        deflater.end()
        val png = ByteArrayOutputStream()
        DataOutputStream(png).use { out ->
            out.writeLong(PNG_SIGNATURE)
            val header = ByteArrayOutputStream()
            DataOutputStream(header).apply {
                writeInt(WIDTH)
                writeInt(HEIGHT)
                write(byteArrayOf(8, 2, 0, 0, 0)) // Eight bits for each of red, green and blue.
            }
            out.chunk("IHDR", header.toByteArray())
            out.chunk("IDAT", rows.toByteArray())
            out.chunk("IEND", ByteArray(0))
        }
        return png.toByteArray()
    }

    private fun DataOutputStream.chunk(name: String, data: ByteArray) {
        val body = name.encodeToByteArray() + data
        writeInt(data.size)
        write(body)
        writeInt(CRC32().apply { update(body) }.value.toInt())
    }
}
