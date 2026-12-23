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
    private val moods = intArrayOf(0xF2B632, 0x4FA98F, 0x8FA3AD, 0x5669B0, 0xC4553B)

    /** A column for each month. */
    fun columns(draft: Boolean) = draw {
        for (month in 0 until 12) for (day in 0 until 31) {
            box(13 + month * 15, 30 + day * 10, 12, 7, color(month * 31 + day, draft), outline = draft)
        }
    }

    /** Twelve small months. */
    fun months(draft: Boolean) = draw {
        for (month in 0 until 12) for (day in 0 until 30) {
            val x = 14 + month % 3 * 62 + day % 6 * 9
            val y = 34 + month / 3 * 80 + day / 6 * 9
            box(x, y, 7, 7, color(month * 31 + day, draft), outline = draft)
        }
    }

    /** One long list of days. */
    fun list(draft: Boolean) = draw {
        for (day in 0 until 9) {
            box(14, 26 + day * 37, 28, 28, color(day, draft), outline = draft)
            box(52, 36 + day * 37, 130 - day % 3 * 24, 7, if (draft) PENCIL else 0x495156, outline = false)
        }
    }

    private fun color(day: Int, draft: Boolean) = if (draft) PENCIL else moods[day * 7 % 11 % moods.size]

    private class Canvas {
        val pixels = IntArray(WIDTH * HEIGHT) { PAPER }

        fun box(x: Int, y: Int, width: Int, height: Int, color: Int, outline: Boolean) {
            for (row in y until y + height) for (column in x until x + width) {
                val edge = row == y || row == y + height - 1 || column == x || column == x + width - 1
                if (edge || !outline) pixels[row * WIDTH + column] = color
            }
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
            out.writeLong(-0x76afb1b8f2f5e5f6L) // The PNG signature, 89 50 4E 47 0D 0A 1A 0A.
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
