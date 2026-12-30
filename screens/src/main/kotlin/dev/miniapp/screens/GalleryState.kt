package dev.miniapp.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import kotlin.math.abs

/**
 * One app in the moving gallery.
 *
 * @param maker null if nobody has made it, or if it says nothing about its maker.
 * @param words the sentence it was made from, or empty if it isn't known.
 * @param tall its height for a width of 1.
 */
data class Piece(
    val id: String,
    val name: String,
    val maker: String?,
    val words: String,
    val tall: Float,
    val mine: Boolean = false,
)

internal const val COLUMNS = 3
/** The columns move at different speeds, so that the wall feels loose. */
private val SPEEDS = listOf(0.8f, 1.15f, 0.95f)

/** Where everything on the wall is. All in pixels. */
internal class Wall(val pieces: List<Piece>, val width: Float, gap: Float) {
    val column = (width - gap * (COLUMNS - 1)) / COLUMNS
    val heights = pieces.map { it.tall * column }
    private val step = column + gap
    private val total = FloatArray(COLUMNS)
    private val start =
        FloatArray(pieces.size).also {
            for (i in pieces.indices) {
                it[i] = total[i % COLUMNS]
                total[i % COLUMNS] += heights[i] + gap
            }
        }
    private val lead = heights.max()

    /** The top left corner. An app that leaves at one end comes back at the other, out of sight. */
    fun at(i: Int, offset: Float): Offset {
        val c = i % COLUMNS
        return Offset(c * step, (start[i] + offset * SPEEDS[c]).mod(total[c]) - lead)
    }
    fun middle(i: Int, offset: Float) = at(i, offset).y + heights[i] / 2
}

/**
 * Where the gallery is and which apps are still drawings. It lasts while other screens are open, so the gallery goes on
 * where it was.
 *
 * @param ideas pieces that nobody has made. They stay drawings, and no other piece becomes one. Null to draw all of
 * them again and again.
 */
@Stable
class GalleryState(internal val ideas: Set<String>? = null) {
    internal var offset by mutableFloatStateOf(0f)
    internal var held by mutableStateOf(false)
    /** The apps that are drawings now. Null until the gallery was shown, where it draws apps itself. */
    private var drawings by mutableStateOf(ideas)
    internal val drafts get() = drawings.orEmpty()
    private var center = 0f
    /** The app that is made in front of the person: its sentence is written on it, then its picture is drawn. */
    internal var making by mutableStateOf<String?>(null)
    internal var written by mutableIntStateOf(0)
    /** How much of that picture is drawn. */
    internal val drawn = Animatable(1f)
    /** How many were made that way. After a few, the wall rests. */
    internal var made = 0
    /** The sentence that was told last. It is there again when the person comes back. */
    internal var last: Piece? = null
    /** The apps that were told about last. They wait before their turn comes again. */
    private val told = ArrayDeque<String>()
    private var wall: Wall? = null
    private val placed = mutableMapOf<String, LayoutCoordinates>()
    private var space: LayoutCoordinates? = null

    /** The apps that are drawings now, also before the gallery was [shown] for the first time. */
    internal fun draftsAmong(pieces: List<Piece>) =
        drawings ?: pieces.filterIndexed { i, _ -> i % 5 == 1 || i % 4 == 2 }.map { it.id }.toSet()

    /** The gallery stands like this now. */
    internal fun shown(wall: Wall, center: Float) {
        this.wall = wall
        this.center = center
        drawings = draftsAmong(wall.pieces)
    }

    internal fun sketch(id: String) { drawings = drafts + id }
    internal fun ink(id: String) { drawings = drafts - id }
    internal fun place(id: String, at: LayoutCoordinates) { placed[id] = at }
    internal fun placeSpace(at: LayoutCoordinates) { space = at }

    /** Where an app is on the screen now, so that it can grow from there. */
    fun boundsOf(id: String): Rect? = placed[id]?.takeIf { it.isAttached }?.boundsInRoot()
    /** Where the empty space is on the screen now. */
    fun spaceBounds(): Rect? = space?.takeIf { it.isAttached }?.boundsInRoot()

    /** The place in the middle column that is closest to the center. */
    fun closest(): Int =
        wall?.let { w -> w.pieces.indices.filter { it % COLUMNS == 1 }.minBy { abs(w.middle(it, offset) - center) } } ?: 1

    /**
     * The next app to tell about. It is in full view. Where the gallery draws apps itself, it is one that still is a
     * drawing if there is one. Where some are ideas for good, a real app comes first, because only that one can be
     * shown to end in ink.
     */
    internal fun next(): Piece? {
        val w = wall ?: return null
        val seen =
            w.pieces.indices.filter {
                !w.pieces[it].mine && w.pieces[it].words.isNotEmpty() && w.pieces[it].id !in told && w.at(it, offset).y > 0 && w.middle(
                    it,
                    offset,
                ) + w.heights[it] / 2 < center * 2
            }
                .sortedBy { abs(w.middle(it, offset) - center) }.map { w.pieces[it] }
        return (
            seen.firstOrNull {
                (it.id in drafts) == (ideas == null)
            } ?: seen.firstOrNull()
            )?.also {
            told += it.id
            if (told.size > 7) told.removeFirst()
        }
    }
    /** Apps that are out of sight can be drawn again. */
    internal fun renew() {
        val w = wall?.takeIf { ideas == null } ?: return
        for (i in w.pieces.indices) if (i % 2 == 0 && !w.pieces[i].mine && w.middle(i, offset).let {
                it < -w.heights[i] || it > center * 2 + w.heights[i]
            } && w.pieces[i].id !in drafts
        ) sketch(w.pieces[i].id)
    }
}
