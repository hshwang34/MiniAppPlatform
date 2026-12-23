package dev.miniapp.studio

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.miniapp.core.Refusal
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.OpensChoice
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.Picture
import dev.miniapp.studio.connection.isFileId
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface InstallState {
    data object Idle : InstallState

    /** Fetching the package, or checking it. */
    data object Checking : InstallState

    /** @param madeElsewhere it would replace an app that this conversation never installed. */
    class Asking(val app: CheckedApp, val madeElsewhere: Boolean) : InstallState

    data object Installing : InstallState

    class Failed(val message: String) : InstallState

    class Done(val accessTurnedOff: Boolean) : InstallState
}

internal class StudioModel(
    private val studio: Studio,
    private val connection: BuilderConnection,
    private val key: String,
) : ViewModel() {
    private val store = studio.store
    val sync = ProjectSync(store, connection, key)
    val isPractice = connection.isPractice

    /** Null until it has been read from storage. */
    val project = MutableStateFlow<Project?>(null)
    val message = TextFieldState()
    val install = MutableStateFlow<InstallState>(InstallState.Idle)

    val addingPhotos = MutableStateFlow(false)
    val photoProblem = MutableStateFlow<String?>(null)

    /** True once something could not be written. What is on the screen may then be newer than what is kept. */
    val storageFailed = MutableStateFlow(false)
    private val onFailure = CoroutineExceptionHandler { _, problem ->
        if (problem is IOException) storageFailed.value = true else throw problem
    }
    private val saving = CoroutineScope(viewModelScope.coroutineContext + onFailure)

    init {
        saving.launch {
            message.setTextAndPlaceCursorAtEnd(store.read(key).draft.text)
            saving.launch { sync.run() }
            saving.launch { keepDraft() }
            store.project(key).collect { project.value = it }
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun keepDraft() {
        saving.launch {
            snapshotFlow { message.text.toString() }.debounce(300.milliseconds).collect(::saveText)
        }
        // What the builder didn't take comes back in front of anything written since.
        store.project(key).filter { it.returned != null }.onEach { project ->
            val returned = project.returned ?: return@onEach
            val text = listOf(returned.text, message.text.toString()).filter(String::isNotBlank).joinToString("\n")
            message.setTextAndPlaceCursorAtEnd(text)
            store.update(key) {
                it.copy(draft = Draft(text, (returned.photos + it.draft.photos).take(MAX_PHOTOS)), returned = null)
            }
        }.collect()
    }

    private suspend fun saveText(text: String) {
        store.update(key) { it.copy(draft = it.draft.copy(text = text)) }
    }

    /** Adds dictated words to the field, where they can be changed. It never sends them. */
    fun addWords(words: String) {
        val before = message.text.toString().trimEnd()
        val text = if (before.isEmpty()) words.trim() else "$before ${words.trim()}"
        message.setTextAndPlaceCursorAtEnd(text.take(MAX_TEXT))
    }

    /** Adds as many as there is room for. Only the smaller copies are kept. */
    fun addPhotos(uris: List<Uri>, resolver: ContentResolver) {
        if (uris.isEmpty() || addingPhotos.value) return
        addingPhotos.value = true
        photoProblem.value = null
        saving.launch {
            try {
                val room = MAX_PHOTOS - store.read(key).draft.photos.size
                var unreadable = 0
                for (uri in uris.take(room)) {
                    val jpeg = try {
                        readPhoto(resolver, uri)
                    } catch (_: IOException) {
                        unreadable++
                        continue
                    }
                    val name = store.addPhoto(key, jpeg)
                    store.update(key) {
                        it.copy(draft = it.draft.copy(photos = (it.draft.photos + name).take(MAX_PHOTOS)))
                    }
                }
                photoProblem.value = when {
                    unreadable > 0 -> "Some photos couldn't be read, so they weren't added."
                    uris.size > room -> "Only $MAX_PHOTOS photos fit in one message."
                    else -> null
                }
            } finally {
                addingPhotos.value = false
            }
        }
    }

    fun removePhoto(name: String) {
        photoProblem.value = null
        saving.launch { store.update(key) { it.copy(draft = it.draft.copy(photos = it.draft.photos - name)) } }
    }

    /** Only ever called by the Send button. */
    fun send() {
        if (addingPhotos.value) return
        photoProblem.value = null
        val text = message.text.toString().trim().take(MAX_TEXT)
        if (text.isEmpty()) return
        saving.launch {
            var taken = false
            store.update(key) { project ->
                taken = Conversation(project).canWrite
                if (!taken) project else project.add(Action.Say(text, project.draft.photos))
                    .copy(draft = Draft(), firstWords = project.firstWords.ifEmpty { text.take(200) })
            }
            if (taken) message.setTextAndPlaceCursorAtEnd("")
        }
    }

    fun choose(event: OpensChoice, choice: String) = act { project ->
        project.takeIf { Conversation(it).open?.id == event.id }?.add(Action.Choose(event.id, choice))?.let {
            if (event is BuilderEvent.Preview && choice == BuilderEvent.Preview.APPROVE) {
                it.copy(approved = it.approved + event.id)
            } else it
        }
    }

    fun stop() = act { project -> project.takeIf { Conversation(it).canStop }?.add(Action.Cancel) }

    /** Works out the change from the saved state, so that a second quick tap changes nothing. */
    private fun act(change: (Project) -> Project?) {
        saving.launch { store.update(key) { change(it) ?: it } }
    }

    private fun Project.add(action: Action) =
        copy(outbox = outbox + Outgoing(requestId = ProjectStore.newKey(), action = action))

    // Installing

    /** Fetches the package and has the platform check it. It is installed only by [confirmInstall]. */
    fun checkPackage(ready: BuilderEvent.Ready) {
        if (install.value is InstallState.Checking || install.value is InstallState.Installing) return
        install.value = InstallState.Checking
        viewModelScope.launch {
            install.value = try {
                val bytes = store.file(key, ready.file.fileId) { download(ready.file) }
                val app = studio.installer.check(bytes)
                val installed = app.installedAppId
                val project = store.read(key)
                when {
                    !project.allows(app, ready) ->
                        InstallState.Failed("This package is not the app you approved. Nothing was installed.")
                    installed != null && project.isFromElsewhere(app) -> InstallState.Failed(
                        "This app is already on your phone, but it wasn't installed from this conversation.",
                    )
                    installed != null -> {
                        keepInstalled(app, installed)
                        InstallState.Idle
                    }
                    else -> InstallState.Asking(app, madeElsewhere = project.isFromElsewhere(app))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Refusal) {
                InstallState.Failed(e.message)
            } catch (_: BuilderProblem) {
                InstallState.Failed("The app couldn't be fetched from your computer. Nothing was installed.")
            } catch (_: Exception) {
                InstallState.Failed("The app couldn't be checked. Nothing was installed.")
            }
        }
    }

    private suspend fun download(file: BuilderEvent.PackageFile): ByteArray {
        val bytes = connection.file(file.fileId, MAX_PACKAGE_BYTES)
        val hash = withContext(Dispatchers.Default) {
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
        // Not a safety check, which is the platform's signature check. It keeps a broken download from staying.
        if (hash != file.sha256) throw BuilderProblem.Unreachable("The package arrived damaged")
        return bytes
    }

    /** The person tapped Install. Goes on even if they leave the screen at once. */
    fun confirmInstall() {
        val app = (install.value as? InstallState.Asking)?.app ?: return
        install.value = InstallState.Installing
        studio.scope.launch {
            install.value = try {
                store.update(key) { it.copy(installTapped = true) }
                val result = app.install()
                keepInstalled(app, result.appId)
                InstallState.Done(result.assistantAccessTurnedOff)
            } catch (e: Refusal) {
                InstallState.Failed(e.message)
            } catch (_: Exception) {
                InstallState.Failed("The app couldn't be installed. Please try again.")
            }
        }
    }

    fun closeInstall() {
        if (install.value !is InstallState.Installing) install.value = InstallState.Idle
    }

    private suspend fun keepInstalled(app: CheckedApp, appId: String) {
        store.update(key) { it.copy(installed = Installed(appId, app.name, app.versionCode)) }
    }

    // Pictures

    /** Null when it can't be fetched or isn't a picture. */
    suspend fun picture(picture: Picture): ImageBitmap? {
        if (!isFileId(picture.fileId)) return null
        return try {
            val bytes = store.file(key, picture.fileId) { connection.file(picture.fileId, MAX_PICTURE_BYTES) }
            withContext(Dispatchers.IO) { decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun ownPhoto(name: String): ImageBitmap? = withContext(Dispatchers.IO) {
        try {
            decode(ImageDecoder.createSource(store.photo(key, name)))
        } catch (_: IOException) {
            null
        }
    }

    /** Never larger than a screen needs, whatever size the picture claims to have. */
    private fun decode(source: ImageDecoder.Source): ImageBitmap =
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > MAX_SHOWN) decoder.setTargetSampleSize((longest + MAX_SHOWN - 1) / MAX_SHOWN)
        }.asImageBitmap()

    override fun onCleared() {
        val text = message.text.toString()
        studio.scope.launch(onFailure) {
            // The last words may not have been saved yet.
            if (project.value != null) saveText(text)
            withTimeoutOrNull(1.minutes) { sync.sendRest() }
        }
    }

    private companion object {
        const val MAX_PACKAGE_BYTES = 10L * 1024 * 1024
        const val MAX_PICTURE_BYTES = 4L * 1024 * 1024
        const val MAX_SHOWN = 1_600
    }
}
