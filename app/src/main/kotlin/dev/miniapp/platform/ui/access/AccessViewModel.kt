package dev.miniapp.platform.ui.access

import android.content.Context
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.AppAccess as OutsideAccess
import dev.miniapp.core.AssistantAccess
import dev.miniapp.core.Gateway
import dev.miniapp.core.InstalledApp
import dev.miniapp.core.Manifest
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.platform.Shortcuts
import dev.miniapp.platform.connections.AccessSwitches
import dev.miniapp.platform.connections.LocationPermission
import dev.miniapp.platform.connections.PlatformAsker
import dev.miniapp.platform.ui.PlatformViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * @property manifest null when it can't be read, for example since an update of the platform with stricter rules.
 * @property outside the blocks and addresses the app asks for, its notifications and its request log. Null when the
 * description can't be read.
 */
data class AppAccess(
    val app: InstalledApp,
    val manifest: Manifest?,
    val assistant: AssistantAccess,
    val outside: OutsideAccess? = null,
)

@HiltViewModel
class AccessViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gateway: Gateway,
    asker: PlatformAsker,
    val location: LocationPermission,
) : PlatformViewModel() {
    /** The gateway's own, so that the screen names exactly what the gateway allows. */
    val catalog get() = gateway.catalog
    private val _access = MutableStateFlow<AppAccess?>(null)
    val access: StateFlow<AppAccess?> = _access.asStateFlow()
    private val switches = AccessSwitches(gateway, asker)

    /** Fair, so taps are saved in the order they were made. */
    private val saving = Mutex()

    fun load(appId: String) = attempt { saving.withLock { refresh(appId) } }

    fun set(appId: String, change: (AssistantAccess) -> AssistantAccess) {
        // Shown at once, so a second quick tap starts from what the first one chose.
        _access.update { it?.copy(assistant = change(it.assistant)) }
        attempt {
            saving.withLock {
                try {
                    gateway.updateAssistantAccess(appId, change)
                } catch (e: Exception) {
                    refresh(appId)
                    throw e
                }
            }
        }
    }

    /** A block, or the app's own addresses as the block `web`. The screen shows what was saved, whatever was tapped. */
    fun setBlock(appId: String, block: String, on: Boolean, operations: Set<String>? = null) = attempt {
        saving.withLock {
            try {
                switches.set(appId, block, on, operations)
            } finally {
                refresh(appId)
            }
        }
    }

    fun setNotifications(appId: String, on: Boolean) = attempt {
        saving.withLock {
            try {
                gateway.setNotifications(appId, on)
            } finally {
                refresh(appId)
            }
        }
    }

    fun addShortcut(app: InstalledApp) = attempt {
        if (!Shortcuts.requestPin(context, app)) throw Refusal(
            RefusalCode.PHONE_UNSUPPORTED,
            "Your home screen app doesn't support shortcuts.",
        )
    }

    private suspend fun refresh(appId: String) {
        _access.value = gateway.accessOf(appId)
    }
}

internal suspend fun Gateway.accessOf(appId: String): AppAccess {
    val app = app(appId)
    val manifest = try {
        Manifest.parse(app.manifestText, catalog)
    } catch (_: Exception) {
        null
    }
    val outside = manifest?.let {
        try {
            appAccess(appId)
        } catch (_: Refusal) {
            null
        }
    }
    return AppAccess(app, manifest, assistantAccess(appId), outside)
}
