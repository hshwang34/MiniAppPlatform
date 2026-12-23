package dev.miniapp.core

/** How much of the board's width a tile takes, in [columns]. A phone shows four. */
enum class TileSize(val columns: Int) { SMALL(2), WIDE(4) }

/** Where one app is on the board. Its place is its position in the list. */
data class Tile(val appId: String, val size: TileSize)

/** One tile with what the person sees on it. */
data class BoardApp(val app: InstalledApp, val size: TileSize, val savedItems: Int)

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
