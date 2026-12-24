package dev.miniapp.studio.connection

import java.nio.ByteBuffer

/*
 * An AI wrote what a draft shows, from what a person typed or photographed. So nothing in it is taken at its word:
 * these rules decide what is shown at all. They are the numbers' half of "Showing a draft safely" in the contract. The
 * words' half is where they are shown, as plain text.
 */

/** The most that a picture from the builder may be. It promises this, and the phone checks it before decoding. */
object PictureLimits {
    const val WIDTH = 1_648
    const val HEIGHT = 3_660
    const val BYTES = 4L * 1024 * 1024
}

private const val MAX_SCREENS = 8
private const val MAX_PARTS = 80
private const val MAX_IDEAS = 3

internal const val PNG_SIGNATURE = -0x76afb1b8f2f5e5f6L // 89 50 4E 47 0D 0A 1A 0A
private const val IHDR = 0x49484452
private const val HEADER_BYTES = 33

/** True when it is worth asking for. */
val Picture.isUsable get() = isFileId(fileId) && width in 1..PictureLimits.WIDTH && height in 1..PictureLimits.HEIGHT

/**
 * True when [bytes] start like a PNG of exactly the size that was announced. Reads only the header, so a small file
 * that would unpack into a huge picture is refused before anything is unpacked. Another size would also put every part
 * of a draft in the wrong place.
 */
fun Picture.fits(bytes: ByteArray): Boolean {
    if (!isUsable || bytes.size < HEADER_BYTES || bytes.size > PictureLimits.BYTES) return false
    val header = ByteBuffer.wrap(bytes)
    return header.getLong() == PNG_SIGNATURE && header.getInt() == 13 && header.getInt() == IHDR &&
        header.getInt() == width && header.getInt() == height
}

/**
 * The same draft without what can't be shown or tapped safely: pictures that are too large, parts that reach outside
 * their picture, parts that lead to a screen that isn't there, and anything beyond what the contract allows.
 */
fun BuilderEvent.Draft.safe(): BuilderEvent.Draft {
    val shown = screens.take(MAX_SCREENS).filter { it.picture.isUsable }.distinctBy { it.id }
    val names = shown.map { it.id }.toSet()
    return copy(
        screens = shown.map { screen ->
            screen.copy(
                parts = screen.parts.take(MAX_PARTS)
                    .filter { it.isInside(screen.picture) && (it.leadsTo == null || it.leadsTo in names) }
                    .distinctBy { it.id }
                    // The smaller ones last, so that they lie above a larger one around them.
                    .sortedByDescending { it.width.toLong() * it.height },
            )
        },
        ideas = ideas.take(MAX_IDEAS),
    )
}

/** Counted in long numbers, because two large ones added together could pass for a small one. */
private fun BuilderEvent.DraftPart.isInside(picture: Picture) = x >= 0 && y >= 0 && width > 0 && height > 0 &&
    x.toLong() + width <= picture.width && y.toLong() + height <= picture.height
