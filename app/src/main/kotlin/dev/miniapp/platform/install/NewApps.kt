package dev.miniapp.platform.install

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Apps that are new on this phone, until the person has been told that the assistant may not use them yet. Kept on the
 * phone, because an app from Studio is installed while the platform is in the background, where Android may end it.
 */
class NewApps(private val kept: Kept) {
    interface Kept {
        fun read(): List<String>
        fun write(appIds: List<String>)
    }

    private val _waiting = MutableStateFlow(kept.read())
    /** App IDs, the first one to be told about first. */
    val waiting: StateFlow<List<String>> = _waiting.asStateFlow()

    fun add(appId: String) = change { it - appId + appId }

    fun introduced(appIds: Collection<String>) = change { it - appIds.toSet() }

    @Synchronized
    private fun change(how: (List<String>) -> List<String>) {
        val before = _waiting.value
        _waiting.update(how)
        if (_waiting.value != before) kept.write(_waiting.value)
    }

    class Preferences(context: Context) : Kept {
        private val preferences by lazy { context.getSharedPreferences("new-apps", Context.MODE_PRIVATE) }
        override fun read() = preferences.getString(KEY, null).orEmpty().split(',').filter { it.isNotEmpty() }
        override fun write(appIds: List<String>) = preferences.edit { putString(KEY, appIds.joinToString(",")) }
    }

    private companion object {
        const val KEY = "waiting"
    }
}
