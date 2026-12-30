package dev.miniapp.core

/** How much of the board's width a tile takes, in [columns]. A phone shows four. */
enum class TileSize(val columns: Int) { SMALL(2), WIDE(4) }

/** Where one app is on the board. Its place is its position in the list. */
data class Tile(val appId: String, val size: TileSize)

/** One tile with what the person sees on it. */
data class BoardApp(val app: InstalledApp, val size: TileSize, val savedItems: Int)

/** The board, as the person arranged it. The assistant and mini-apps have no way to change it. */
internal class Tiles(private val store: Store, private val versions: Versions) {
    suspend fun board(): List<BoardApp> = store.read { tx ->
        val apps = tx.apps()
        val byId = apps.associateBy { it.appId }
        arrange(tx.tiles(), apps).map {
            BoardApp(byId.getValue(it.appId), it.size, tx.recordUsage(it.appId).count)
        }
    }

    /** Starts from the board as it is saved now, so an app installed in the meantime keeps its tile. */
    suspend fun change(appId: String, change: (List<Tile>) -> List<Tile>) {
        store.transaction { tx ->
            tx.requireApp(appId)
            tx.setTiles(change(arrange(tx.tiles(), tx.apps())))
        }
        versions.changed()
    }
}

/** Fills rows of [columns] in order, and never moves a later tile up into a gap. A tile is at most one row wide. */
fun List<BoardApp>.rows(columns: Int): List<List<BoardApp>> {
    val rows = mutableListOf<MutableList<BoardApp>>()
    var free = 0
    for (item in this) {
        val width = minOf(item.size.columns, columns)
        if (width > free) {
            rows += mutableListOf<BoardApp>()
            free = columns
        }
        rows.last() += item
        free -= width
    }
    return rows
}

/**
 * Puts every app on the board once. Saved tiles keep their place and size, and apps without one go to the
 * end, so that nothing the person knows moves. The first app on an empty board gets a wide tile.
 */
internal fun arrange(saved: List<Tile>, apps: List<InstalledApp>): List<Tile> {
    val installed = apps.map { it.appId }.toSet()
    val kept = saved.filter { it.appId in installed }
    val missing = installed - kept.map { it.appId }.toSet()
    return kept + missing.mapIndexed { index, appId ->
        Tile(appId, if (kept.isEmpty() && index == 0) TileSize.WIDE else TileSize.SMALL)
    }
}

/** Puts one app at place [to], counted from 0 without that app. A place beyond either end means that end. */
internal fun move(tiles: List<Tile>, appId: String, to: Int): List<Tile> {
    val tile = tiles.first { it.appId == appId }
    val others = tiles - tile
    val place = to.coerceIn(0, others.size)
    return others.take(place) + tile + others.drop(place)
}

internal fun resize(tiles: List<Tile>, appId: String, size: TileSize): List<Tile> =
    tiles.map { if (it.appId == appId) it.copy(size = size) else it }
