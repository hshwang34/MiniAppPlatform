package dev.miniapp.platform.ui.question

import android.content.Context
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.visibleText
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.connections.LocationPermission
import dev.miniapp.platform.connections.locationLeftover
import dev.miniapp.platform.install.Remover
import dev.miniapp.platform.ui.PlatformViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * @property hasIcon whether the person put it on the phone's home screen. Android lets nobody else take it away.
 * @property leftover what stays on the phone and the person may want to take back, such as Android's permission for
 * location when no other app uses it.
 */
data class RemoveQuestion(
    val appId: String,
    val name: String,
    val savedItems: Int,
    val hasIcon: Boolean,
    val leftover: String? = null,
) {
    val lines: List<String> get() = listOfNotNull(
        when (savedItems) {
            0 -> "Nothing is saved in it. Its history is deleted."
            1 -> "Deletes its 1 saved item and its history."
            else -> "Deletes its $savedItems saved items and its history."
        } + " This can't be undone.",
        "Its home screen icon stops working. You can remove it there.".takeIf { hasIcon },
        leftover,
    )
}

/** Asks before an app is removed. Home and the Access screen each have one. */
@HiltViewModel
class RemoveViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    private val remover: Remover,
    private val location: LocationPermission,
) : PlatformViewModel() {
    private val _asked = MutableStateFlow<RemoveQuestion?>(null)
    val asked: StateFlow<RemoveQuestion?> = _asked.asStateFlow()

    private val _removed = MutableStateFlow<String?>(null)
    /** The name of an app that was just removed, until the screen has said so. */
    val removed: StateFlow<String?> = _removed.asStateFlow()

    init {
        // The assistant can still save something while the question is open.
        gateway.version.onEach {
            attempt {
                val before = asked.value ?: return@attempt
                // Unless the person has answered by now.
                _asked.compareAndSet(before, question(before.appId))
            }
        }.launchIn(viewModelScope)
    }

    fun ask(appId: String) = attempt { _asked.value = question(appId) }

    /** Null when the app is gone. */
    private suspend fun question(appId: String): RemoveQuestion? {
        val board = gateway.board()
        val one = board.find { it.app.appId == appId } ?: return null
        fun manifest(app: InstalledApp) = try {
            Manifest.parse(app.manifestText, gateway.catalog)
        } catch (_: Exception) {
            null
        }
        val leftover = locationLeftover(
            manifest(one.app),
            board.filter { it.app.appId != appId }.map { manifest(it.app) },
            gateway.catalog,
            location.granted,
        )
        return RemoveQuestion(
            appId,
            visibleText(one.app.name),
            one.savedItems,
            Shortcuts.isPinned(context, appId),
            leftover,
        )
    }

    fun leave() {
        _asked.value = null
    }

    /** The screen has said which app was removed. */
    fun told() {
        _removed.value = null
    }

    fun remove() {
        // Taken away first, so a second tap finds nothing to remove.
        val app = asked.value ?: return
        _asked.value = null
        attempt {
            remover.remove(app.appId)
            _removed.value = app.name
        }
    }
}
