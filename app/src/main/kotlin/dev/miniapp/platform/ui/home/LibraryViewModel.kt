package dev.miniapp.platform.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.core.BoardApp
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Pressed
import dev.miniapp.core.ReceiptSummary
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.core.TileSize
import dev.miniapp.core.WidgetButton
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.install.DraftOnHome
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.decode
import dev.miniapp.platform.ui.home.TileFaces
import dev.miniapp.platform.ui.home.TilePicture
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.web.WidgetPainter
import dev.miniapp.screens.TileStatus
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val gateway: Gateway,
    private val screens: LastScreens,
    internal val faces: TileFaces,
    private val widgets: WidgetPictures,
    private val painter: WidgetPainter,
    draftOnHome: DraftOnHome,
) : PlatformViewModel() {
    /** The app that is still being made in Studio. */
    val draft = draftOnHome.app
    /** Changes with every new picture. */
    val pictures = screens.version
    /** Changes with everything that could make a picture old, also when the number of saved items stays the same. */
    val changes = gateway.version

    private val _apps = MutableStateFlow<List<BoardApp>?>(null)
    /** Null until the first load. */
    val apps: StateFlow<List<BoardApp>?> = _apps.asStateFlow()

    private val _changesOff = MutableStateFlow<List<InstalledApp>>(emptyList())
    /** Where an upgrade turned changes by the assistant off, until the person decides. */
    val changesOff: StateFlow<List<InstalledApp>> = _changesOff.asStateFlow()
    private val _steps = MutableStateFlow<List<Step>>(emptyList())
    /** What to go back to, oldest first, since arranging started. */
    val steps: StateFlow<List<Step>> = _steps.asStateFlow()
    private val oneAtATime = Mutex()

    /** Which apps have a widget, by app and version. Read once from the app's files. */
    private val withWidget = mutableStateMapOf<String, Boolean>()
    /** What each widget's tile shows now. The tiles read this, so a tile that comes back has its picture at once. */
    internal val widgetFaces = mutableStateMapOf<String, WidgetFace>()
    /** How each widget's tile looks on the screen now. Without it nothing can be drawn for it. */
    private val looks = HashMap<String, WidgetLook>()
    /** The last stamp seen for each app, to tell what the person just changed from what only got old. */
    private val stamps = HashMap<String, String>()
    private val oneWidgetAtATime = Mutex()

    init {
        // One after another and each to its end, because a load does more than read: one that stopped half-way could keep
        // steps that no longer fit, or forget which widget the person just changed. The last one is always the newest.
        viewModelScope.launch {
            gateway.version.collect {
                tellingProblems {
                    _changesOff.value = gateway.changesTurnedOff()
                    val board = gateway.board()
                    // The places in the steps were counted with an app that is gone.
                    if (apps.value.orEmpty().any { old -> board.none { it.app.appId == old.app.appId } }) forgetSteps()
                    // Known before the tiles are shown, so none shows the app's last screen where its widget belongs.
                    for (tile in board) isWidget(tile.app)
                    _apps.value = board
                    val here = board.map { it.app.appId }.toSet()
                    screens.keepOnly(here)
                    faces.keepOnly(here)
                    widgets.keepOnly(here)
                    painter.keepOnly(here)
                    looks.keys.retainAll(here)
                    // One app's save changes only that app's stamp, so only its widget is drawn again.
                    for (tile in board) refresh(tile.app)
                }
            }
        }
        // A new picture, or a widget that was stopped or may be tried again.
        merge(widgets.version.drop(1), painter.stopped.drop(1)).onEach {
            attempt { for (tile in apps.value.orEmpty()) refresh(tile.app) }
        }.launchIn(viewModelScope)
    }

    /** Null until it is known. */
    internal fun hasWidget(app: InstalledApp): Boolean? = withWidget[app.appId + "/" + app.revision]

    private suspend fun isWidget(app: InstalledApp): Boolean = hasWidget(app)
        ?: withContext(Dispatchers.IO) { painter.hasWidget(app) }.also {
            withWidget[app.appId + "/" + app.revision] = it
        }

    /** Says how an app's tile looks now. If the app has a widget, its picture for exactly that is found or drawn. */
    internal fun look(app: InstalledApp, look: WidgetLook) {
        if (looks.put(app.appId, look) == look && app.appId in widgetFaces) return
        viewModelScope.launch {
            try {
                refresh(app)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The tile stays as it is, and is looked at again with the next change.
            }
        }
    }

    /**
     * What the tile of an app with a widget shows: its picture if one is kept for exactly the app's data and version,
     * the day, light or dark, the text size and the tile's size. Otherwise a new one is asked for, and until it comes
     * the old one may be shown dimmed, never as current.
     */
    private suspend fun refresh(app: InstalledApp) = oneWidgetAtATime.withLock {
        val look = looks[app.appId] ?: return@withLock
        if (!isWidget(app)) {
            widgetFaces.remove(app.appId)
            return@withLock
        }
        val stamp = try {
            gateway.tileStamp(app.appId)
        } catch (_: Refusal) {
            // Removed in between. Its tile is on its way out.
            return@withLock
        }
        val key = keyOf(app, look, stamp)
        val changed = stamps.put(app.appId, stamp).let { it != null && it != stamp }
        val before = widgetFaces[app.appId]
        val kept = widgets.find(key)
        // The same file is the same picture, so it is not read a second time.
        val picture = if (kept == null) null else before?.takeIf { it.file == kept.file }?.picture ?: decode {
            kept.open()
        }
        widgetFaces[app.appId] = when {
            kept != null && kept.current && picture != null -> WidgetFace(
                TileStatus.READY,
                picture,
                kept.label,
                kept.file,
                kept.facts.buttons,
            )
            painter.isStopped(key) -> WidgetFace(TileStatus.STOPPED)
            else -> {
                painter.request(key, first = changed)
                if (picture != null) WidgetFace(TileStatus.UPDATING, picture, file = kept?.file) else WidgetFace(
                    TileStatus.STARTING,
                )
            }
        }
    }

    /** The button of each app's widget that was tapped and isn't saved yet. */
    internal val pressed = mutableStateMapOf<String, String>()

    /** The person tapped a button on an app's widget: the app's own code for it runs and what it changes is saved. */
    fun press(appId: String, name: String) {
        val look = looks[appId]
        if (look == null || appId in pressed) return
        pressed[appId] = name
        attempt {
            try {
                val key = keyOf(gateway.app(appId), look, gateway.tileStamp(appId))
                if (painter.press(key, name) != Pressed.SAVED) throw Refusal(
                    RefusalCode.TOOL_FAILED,
                    "That didn’t save. Open the app to try again.",
                )
            } finally {
                pressed -= appId
            }
        }
    }

    private fun keyOf(app: InstalledApp, look: WidgetLook, stamp: String) = WidgetKey(
        app.appId, app.revision, stamp, look.day, look.dark, look.textSize,
        look.wide, look.width, look.height,
    )

    /** What the app last showed, or null if something in it has changed since. An old picture never looks current. */
    internal suspend fun picture(app: InstalledApp, dark: Boolean, textSize: Int): TilePicture? {
        val kept = screens.find(app.appId, dark, lastChange(app, gateway.activity(app.appId)), textSize) ?: return null
        return decode { kept.file.inputStream() }?.let { TilePicture(it, kept.exact) }
    }

    fun answerAboutChanges(allow: Boolean) = changesOff.value.map { it.appId }.let { shown ->
        attempt { gateway.answerAboutChanges(shown, allow) }
    }

    /** Moves a tile [by] places from where it is once every earlier tap has been handled. */
    fun move(appId: String, by: Int) = change(appId) { place ->
        gateway.moveTile(appId, (place + by).coerceAtLeast(0))
    }

    fun resize(appId: String, size: TileSize) = change(appId) { gateway.resizeTile(appId, size) }

    private fun change(appId: String, block: suspend (place: Int) -> Unit) = attempt {
        oneAtATime.withLock {
            val board = gateway.board()
            val place = board.indexOfFirst { it.app.appId == appId }
            if (place < 0) return@withLock
            block(place)
            _steps.value += Step(appId, place, board[place].size)
        }
    }

    fun undo() = attempt {
        oneAtATime.withLock {
            val step = steps.value.lastOrNull() ?: return@withLock
            gateway.moveTile(step.appId, step.place)
            gateway.resizeTile(step.appId, step.size)
            _steps.value = steps.value.dropLast(1)
        }
    }

    fun forgetSteps() {
        _steps.value = emptyList()
    }

    /** One tile as it was before a change. */
    data class Step(val appId: String, val place: Int, val size: TileSize)
}

/** How a tile looks on the screen now: everything besides the app's own data that its widget's picture depends on. */
internal data class WidgetLook(
    val day: String,
    val dark: Boolean,
    val textSize: Int,
    val wide: Boolean,
    val width: Int,
    val height: Int,
)

/**
 * What the tile of an app with a widget shows.
 *
 * @property picture null while there is none to show. With [TileStatus.UPDATING] it is an old one.
 * @property label what the widget says its picture shows, for a screen reader.
 * @property buttons the buttons in the picture. None while it is an old one.
 */
internal class WidgetFace(
    val status: TileStatus,
    val picture: ImageBitmap? = null,
    val label: String? = null,
    val file: File? = null,
    val buttons: List<WidgetButton> = emptyList(),
)

/** When what an app shows may last have changed: by a save, by an undo or by a new version of it. */
internal fun lastChange(app: InstalledApp, history: List<ReceiptSummary>): Long =
    (history.flatMap { listOfNotNull(it.savedAt, it.undoneAt) } + app.installedAt).max()
