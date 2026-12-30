package dev.miniapp.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Tells whoever shows something that it was changed, so that they read it again. */
internal class Versions {
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    /** How often each app's data was changed by anything but its own open screen. */
    private val elsewhere = MutableStateFlow<Map<String, Int>>(emptyMap())

    fun changed() = _version.update { it + 1 }

    fun changedElsewhere(appId: String) = elsewhere.update { it + (appId to (it[appId] ?: 0) + 1) }

    /** Only this app's changes, because an app must not notice when another one is used. */
    fun elsewhereIn(appId: String): Flow<Unit> =
        elsewhere.map { it[appId] ?: 0 }.distinctUntilChanged().drop(1).map { }
}
