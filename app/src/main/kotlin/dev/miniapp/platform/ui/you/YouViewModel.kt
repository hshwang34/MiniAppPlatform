package dev.miniapp.platform.ui.you

import android.content.Context
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.core.content.edit
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.BoardApp
import dev.miniapp.core.Gateway
import dev.miniapp.core.Refusal
import dev.miniapp.core.visibleText
import dev.miniapp.platform.BuildConfig
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.data.WidgetKey
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.ui.PlatformViewModel
import dev.miniapp.platform.ui.decode
import dev.miniapp.platform.ui.home.lastChange
import dev.miniapp.platform.ui.home.saved
import dev.miniapp.platform.ui.open
import dev.miniapp.platform.web.WidgetPainter
import dev.miniapp.screens.FACE_COUNT
import dev.miniapp.screens.LONGEST_NAME
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The apps that the person made: all but those that come from the Playground. A remix has an ID of its own, so it counts. */
internal fun List<BoardApp>.madeHere(playground: Set<String>): List<BoardApp> =
    filter { it.app.packageId !in playground }

/** What the picture of an app on You is drawn for. */
internal data class ProfileLook(val day: String, val dark: Boolean, val textSize: Int, val size: IntSize)

/** What stands in the place of an app's picture on You. */
internal sealed interface ProfileFace {
    /** @property current false for an old one, which is dimmed while a new one is drawn. */
    class Widget(val image: ImageBitmap, val current: Boolean) : ProfileFace
    class Screen(val image: ImageBitmap) : ProfileFace
    data class Words(val line: String) : ProfileFace
}

@HiltViewModel
class YouViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val gateway: Gateway,
    private val readyApps: ReadyApps,
    private val screens: LastScreens,
    private val widgets: WidgetPictures,
    private val painter: WidgetPainter,
) : PlatformViewModel() {
    private val kept = context.getSharedPreferences("you", Context.MODE_PRIVATE)
    private val _name = MutableStateFlow(kept.getString(NAME, null) ?: if (BuildConfig.DEBUG) EXAMPLE_NAME else "")
    val name: StateFlow<String> = _name.asStateFlow()
    private val _face = MutableStateFlow(kept.getInt(FACE, 0))
    val face: StateFlow<Int> = _face.asStateFlow()
    private val _following = MutableStateFlow(kept.getStringSet(FOLLOWING, null).orEmpty().toSet())
    val following: StateFlow<Set<String>> = _following.asStateFlow()
    private val _apps = MutableStateFlow<List<BoardApp>?>(null)
    /** Null until the first load. */
    val apps: StateFlow<List<BoardApp>?> = _apps.asStateFlow()
    internal val faces = mutableStateMapOf<String, ProfileFace>()
    private val looks = HashMap<String, ProfileLook>()
    private val oneAtATime = Mutex()

    init {
        attemptLatest(gateway.version) { read() }
        merge(widgets.version.drop(1), painter.stopped.drop(1), screens.version.drop(1)).onEach {
            attempt { refresh() }
        }.launchIn(viewModelScope)
    }

    fun load() = attempt { read() }

    private suspend fun read() {
        _apps.value = gateway.board().madeHere(readyApps.all().map { it.pkg.manifest.id }.toSet())
        refresh()
    }

    fun rename(to: String) {
        _name.value = visibleText(to).trim().take(LONGEST_NAME)
        kept.edit { putString(NAME, name.value) }
    }

    fun newFace() {
        // Seven steps on, so that the color, the eyes and the mouth all change in turn.
        _face.value = (face.value + 7) % FACE_COUNT
        kept.edit { putInt(FACE, face.value) }
    }

    fun follow(person: String) {
        _following.value = if (person in following.value) following.value - person else following.value + person
        kept.edit { putStringSet(FOLLOWING, following.value) }
    }

    /** Says how large an app's picture is on the screen now, and what else it depends on. */
    internal fun look(appId: String, look: ProfileLook) {
        if (looks.put(appId, look) != look) attempt { refresh(appId) }
    }

    private suspend fun refresh(only: String? = null) = oneAtATime.withLock {
        for (made in apps.value.orEmpty()) if (only == null || made.app.appId == only) try {
            looks[made.app.appId]?.let { look -> face(made, look)?.let { faces[made.app.appId] = it } }
        } catch (_: Refusal) {
            // Removed in between. It is gone from the list with the next load.
        }
    }

    /**
     * An app looks as it does on Home: its widget, or its last screen while that is still true, or in words what is
     * saved. The widget is drawn for this place, because the app's tile on Home can be a wide one. Null if there is
     * nothing to show yet.
     */
    private suspend fun face(made: BoardApp, look: ProfileLook): ProfileFace? {
        val app = made.app
        val words = ProfileFace.Words(saved(made.savedItems))
        if (!withContext(Dispatchers.IO) { painter.hasWidget(app) }) {
            val last = screens.find(app.appId, look.dark, lastChange(app, gateway.activity(app.appId)), look.textSize)
            return last?.let { decode { it.file.inputStream() } }?.let { ProfileFace.Screen(it) } ?: words
        }
        val key = WidgetKey(
            app.appId, app.revision, gateway.tileStamp(app.appId), look.day, look.dark, look.textSize,
            wide = false, look.size.width, look.size.height, where = "you-",
        )
        val found = widgets.find(key)
        val picture = found?.let { decode { it.open() } }
        if (found?.current == true && picture != null) return ProfileFace.Widget(picture, current = true)
        if (painter.isStopped(key)) return words
        painter.request(key)
        return picture?.let { ProfileFace.Widget(it, current = false) }
    }

    private companion object {
        const val NAME = "name"
        const val FACE = "face"
        const val FOLLOWING = "following"
    }
}
