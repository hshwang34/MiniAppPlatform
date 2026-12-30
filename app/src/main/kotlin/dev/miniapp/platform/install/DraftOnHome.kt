package dev.miniapp.platform.install

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.assistant.door.Door
import dev.miniapp.core.visibleText
import dev.miniapp.studio.door.UnfinishedApp
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException

/**
 * The app that is still being made, as Studio last told it. Studio runs in the online process and keeps the chat
 * itself. Only a name to show and the key that leads back are kept here, so Home can show it without starting Studio.
 */
@Singleton
class DraftOnHome(private val file: File) {
    @Inject constructor(
        @ApplicationContext context: Context,
    ) : this(File(context.noBackupFilesDir, "draft-on-home.json"))

    private val _app = MutableStateFlow(read())
    val app: StateFlow<UnfinishedApp?> = _app.asStateFlow()

    /** @param told an UnfinishedApp, or null when nothing is being made. What can't be read counts as nothing. */
    @Synchronized
    fun tell(told: String?) {
        val app = told?.let(::parse)
        if (app == _app.value) return
        _app.value = app
        try {
            if (app == null) file.delete() else file.writeText(Door.json.encodeToString(app))
        } catch (_: IOException) {
            // It is shown until this process ends, and told again when Studio opens.
        }
    }

    private fun read() = try {
        if (file.exists()) parse(file.readText()) else null
    } catch (_: IOException) {
        null
    }

    /** The name comes from the process that has the internet, so it is cut and made visible like any text from outside. */
    private fun parse(text: String): UnfinishedApp? = try {
        Door.json.decodeFromString<UnfinishedApp>(text).takeIf { KEY.matches(it.key) }
            ?.let { it.copy(name = visibleText(it.name.trim().take(MAX_NAME))) }?.takeIf { it.name.isNotBlank() }
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val MAX_NAME = 40
        val KEY = Regex("[a-z0-9-]{1,64}")
    }
}
