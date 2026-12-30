package dev.miniapp.screens

import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.selected

/** A button in the picture of an app's widget. Where it is counts in parts of the picture, from 0 to 1. [round] 1 is a circle or a pill. */
data class TileButton(
    val name: String,
    val label: String,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val round: Float,
)

/** What a tile's widget is doing. The platform says this in words, never the widget. */
enum class TileStatus { READY, STARTING, CHANGED, UPDATING, STOPPED, DRAFT }

/** @param line what is true about the app now: what its widget says it shows, such as "Today is empty". */
data class HomeTile(
    val id: String,
    val name: String,
    val line: String,
    val wide: Boolean = false,
    val status: TileStatus = TileStatus.READY,
    /** True while the tile says [line] where its picture would be. It is then not said a second time under the name. */
    val lineAbove: Boolean = false,
    /** The buttons in the picture. While tiles are arranged they do nothing. */
    val buttons: List<TileButton> = emptyList(),
    /** The name of the one that was tapped and isn't saved yet. */
    val pressed: String? = null,
)

/**
 * @param tiles null until they are known.
 * @param show a tile to scroll to, such as an app that was just made.
 * @param arranging while true, a tap selects a tile and nothing opens.
 */
data class HomeState(
    val tiles: List<HomeTile>?,
    val arranging: Boolean = false,
    val selected: String? = null,
    val canUndoStep: Boolean = false,
    val show: String? = null,
    /** True while an empty place asks for an app of the person's own. */
    val invite: Boolean = false,
    /** The newest app that is still being made, with where it stands as its line. It opens its chat. */
    val draft: HomeTile? = null,
    /** The tile that a screen reader's action has just changed. Its new place is told. */
    val moved: String? = null,
    /** What is told above the tiles. When it changes, the screen goes back to the top. */
    val told: Any? = null,
)

class HomeActions(
    val open: (String) -> Unit,
    val access: (String) -> Unit,
    val make: () -> Unit,
    val discover: () -> Unit,
    val history: () -> Unit,
    /** Starts arranging, with the tile that was held selected. */
    val arrange: (String) -> Unit,
    val select: (String) -> Unit,
    /** Moves a tile this many places. */
    val move: (String, Int) -> Unit,
    val resize: (String, Boolean) -> Unit,
    val undoStep: () -> Unit,
    val done: () -> Unit,
    /** Asks whether to remove an app. Without it, removing isn't offered. */
    val remove: ((String) -> Unit)? = null,
    /** Opens the chat that the app was made in, to change it. Without it, changing isn't offered. */
    val change: ((String) -> Unit)? = null,
    /** Goes on with the app that is still being made. */
    val goOn: (String) -> Unit = {},
    /** A tap on a button in an app's picture: the tile and the button's name. */
    val press: (id: String, name: String) -> Unit = { _, _ -> },
)
