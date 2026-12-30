package dev.miniapp.platform.install

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Apps that are new on this phone, until the person has been told that the assistant may not use them yet. An app
 * whose update turned the assistant's access off waits here too, because Home is where the person next looks. Kept on
 * the phone, because an app from Studio is installed while the platform is in the background, where Android may end it.
 */
class NewApps(private val kept: Kept) {
    interface Kept {
        fun read(): List<String>
        fun write(appIds: List<String>)
    }

    // As it is kept: an app that lost its access to an update has a mark after its ID.
    private val entries = MutableStateFlow(kept.read())
    private val _waiting = MutableStateFlow(entries.value.map(::idOf))
    private val _turnedOff = MutableStateFlow(turnedOffIn(entries.value))

    /** App IDs, the first one to be told about first. */
    val waiting: StateFlow<List<String>> = _waiting.asStateFlow()

    /** Those of [waiting] that are not new: an update turned the assistant's access to them off. */
    val turnedOff: StateFlow<Set<String>> = _turnedOff.asStateFlow()

    fun add(appId: String) = change { it.without(setOf(appId)) + appId }

    /** For an update that turned the assistant's access off. An app that is still waiting as new stays new. */
    fun addTurnedOff(appId: String) =
        change { if (appId in it) it else it.without(setOf(appId)) + (appId + TURNED_OFF) }

    fun introduced(appIds: Collection<String>) = change { it.without(appIds.toSet()) }

    @Synchronized
    private fun change(how: (List<String>) -> List<String>) {
        val before = entries.value
        entries.update(how)
        if (entries.value == before) return
        // The set first, so nobody who reads the list finds an app in it that looks new and isn't.
        _turnedOff.value = turnedOffIn(entries.value)
        _waiting.value = entries.value.map(::idOf)
        kept.write(entries.value)
    }

    private fun List<String>.without(appIds: Set<String>) = filter { idOf(it) !in appIds }
    private fun idOf(entry: String) = entry.removeSuffix(TURNED_OFF)
    private fun turnedOffIn(entries: List<String>) = entries.filter { it.endsWith(TURNED_OFF) }.map(::idOf).toSet()

    class Preferences(context: Context) : Kept {
        private val preferences by lazy { context.getSharedPreferences("new-apps", Context.MODE_PRIVATE) }
        override fun read() = preferences.getString(KEY, null).orEmpty().split(',').filter { it.isNotEmpty() }
        override fun write(appIds: List<String>) = preferences.edit { putString(KEY, appIds.joinToString(",")) }
    }

    private companion object {
        const val KEY = "waiting"
        /** No app ID ends like this. */
        const val TURNED_OFF = "!"
    }
}
