package dev.miniapp.platform.ui.home

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.miniapp.core.BoardApp
import dev.miniapp.core.InstalledApp
import dev.miniapp.platform.data.NORMAL_TEXT
import dev.miniapp.platform.ui.home.TilePicture
import dev.miniapp.screens.AppPicture
import dev.miniapp.screens.SavedFace
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * Tells the model how an app's tile looks now, so the widget's picture is found or drawn for exactly that. It shows
 * nothing itself: a tile that has no picture yet still has to ask for one.
 */
@Composable
internal fun WidgetWatch(app: InstalledApp, model: LibraryViewModel, look: WidgetLook?) {
    var settled by remember { mutableStateOf<WidgetLook?>(null) }
    LaunchedEffect(app, look) {
        if (look == null) return@LaunchedEffect
        // A tile that glides or grows has a new size with every frame. Only the size it comes to rest at is drawn.
        if (settled != null && settled != look) delay(SETTLED_MILLIS)
        settled = look
        model.look(app, look)
    }
}

private const val SETTLED_MILLIS = 150L

/** The local day, which changes at midnight and is read again whenever the screen comes back. */
@Composable
internal fun today(): String {
    var day by remember { mutableStateOf(LocalDate.now().toString()) }
    LifecycleResumeEffect(Unit) {
        day = LocalDate.now().toString()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalDateTime.now()
            // A little past midnight, so the day has changed for sure.
            delay(Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMillis() + 1_000)
            day = LocalDate.now().toString()
        }
    }
    return day
}

/** What a tile shows where an app would draw its own. */
internal enum class Face { NOTHING, PICTURE, WORDS }

/**
 * A picture of the app as long as one is true: the one that was just read, or while [keep] the one from before. Without
 * one, the tile says in words what is saved. Until it is known, nothing takes their place for a moment.
 */
internal fun face(known: Boolean, picture: Boolean, kept: Boolean, keep: Boolean): Face = when {
    picture || (kept && keep) -> Face.PICTURE
    known -> Face.WORDS
    else -> Face.NOTHING
}

/**
 * The app as the person left it. Before that, and once something else has changed it, how much is saved in it: the
 * name stands below already, and a picture that is no longer true is never shown.
 *
 * @param keep true while tiles are arranged or one fades away. Its picture then stays as it was, because moving or
 * removing a tile is no news about what is in the app, and a tile that turns blank under the finger looks broken.
 * @param inWords told whether the tile says what is saved in place of a picture.
 */
@Composable
internal fun TileArt(tile: BoardApp, model: LibraryViewModel, keep: Boolean, inWords: (Boolean) -> Unit) {
    val version by model.pictures.collectAsStateWithLifecycle()
    val changes by model.changes.collectAsStateWithLifecycle()
    val dark = isSystemInDarkTheme()
    val textSize = (LocalDensity.current.fontScale * NORMAL_TEXT).roundToInt()
    // While a new one is read, the old one stays.
    var known by remember { mutableStateOf(false) }
    val key = listOf(tile.app, version, changes, dark, textSize)
    // What the picture in [now] was read for.
    var readFor by remember { mutableStateOf<Any?>(null) }
    val now by produceState<TilePicture?>(null, tile.app, version, changes, dark, textSize) {
        value = model.picture(tile.app, dark, textSize)
        readFor = key
        known = true
    }
    // Coming back from the app, the tile starts on what the app just showed, and coming back from another place on
    // what it showed before, if that is still what would be read. So it is never blank on the way.
    var last by remember {
        mutableStateOf(model.faces.justLeft(tile.app.appId) ?: model.faces.unchanged(tile.app.appId, key))
    }
    LaunchedEffect(now) { now?.let { last = it } }
    val face = face(known, now != null, last != null, keep || !known)
    // Told as soon as it is known, so the app's screen opens on what this tile shows.
    if (known) SideEffect {
        model.faces.show(tile.app.appId, tile.app.name, now, readFor)
        inWords(face == Face.WORDS)
    }
    when (face) {
        Face.PICTURE -> (now ?: last)?.let { AppPicture(it.image) }
        Face.WORDS -> SavedFace(saved(tile.savedItems))
        Face.NOTHING -> Unit
    }
}

internal fun saved(items: Int) = when (items) {
    0 -> "Nothing saved yet"
    1 -> "1 saved item"
    else -> "$items saved items"
}
