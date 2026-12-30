package dev.miniapp.platform.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Whether "Remove animations" is on in Android, looked at again whenever the person comes back: the setting can change
 * while the platform is open. Then nothing travels or fades, and every screen is there at once.
 */
@Composable
internal fun motionOff(): Boolean {
    val context = LocalContext.current
    fun off() = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    var off by remember { mutableStateOf(off()) }
    LifecycleResumeEffect(context) {
        off = off()
        onPauseOrDispose { }
    }
    return off
}
