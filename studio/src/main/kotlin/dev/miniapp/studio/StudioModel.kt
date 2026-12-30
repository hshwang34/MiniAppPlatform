package dev.miniapp.studio

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.OpensChoice
import dev.miniapp.studio.connection.BuilderProblem
import dev.miniapp.studio.connection.ScriptedBuilder
import dev.miniapp.studio.connection.isFileId
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface InstallState {
    data object Idle : InstallState

    data object Fetching : InstallState

    /** Would replace [app], which this conversation never installed. */
    class Replaces(val app: InstalledApp) : InstallState

    /**
     * [app] is on this phone in the version that was made here, or a newer one. The platform would refuse to install
     * over it, so there is nothing to install and only something to open.
     */
    class AlreadyThere(val app: InstalledApp, val newer: Boolean) : InstallState

    /** The platform has the package, and asks the person on its own screen. */
    data object Asking : InstallState

    class Failed(val message: String) : InstallState

    class Done(val accessTurnedOff: Boolean) : InstallState
}

/**
 * What stands in the way of handing [ready] to the platform, or null when nothing does.
 *
 * @param there what the platform has under the same name, which may come from another chat.
 * @param replace true once the person was told that this replaces an app from somewhere else.
 */
internal fun beforeInstall(
    project: Project,
    ready: BuilderEvent.Ready,
    there: InstalledApp?,
    replace: Boolean,
): InstallState? = when {
    !project.allows(ready) -> InstallState.Failed("This isn't the app you approved. Nothing was installed.")
    there == null -> null
    // Asking would only be refused. Said here once, so that nobody goes round between Install and Replace.
    there.version >= ready.version -> InstallState.AlreadyThere(there, newer = there.version > ready.version)
    project.installed == null && !replace -> InstallState.Replaces(there)
    else -> null
}

/**
 * The version that the demo would build after [proposal], or null when a real builder asks, whose next version nobody
 * knows before it is built. The demo counts on from the last version it finished in this chat, and starts at 1.
 */
internal fun demoVersion(project: Project, proposal: BuilderEvent.Proposal, onPhone: Boolean): Int? =
    if (!onPhone || proposal.id > project.scriptedUpTo) null
    else (project.events.filterIsInstance<BuilderEvent.Ready>().lastOrNull()?.version ?: 0) + 1

/** Puts unsent words back. Someone can already be typing before they have been read, and those words stay too. */
internal fun TextFieldState.putBack(unsent: String) {
    if (unsent.isNotEmpty()) edit { replace(0, 0, unsent) }
}

internal class StudioModel(
    private val studio: Studio,
    private val connection: BuilderConnection,
    private val key: String,
) : ViewModel() {
    private val store = studio.store
    val sync = ProjectSync(store, connection, key)
    val isOnPhone = connection.isOnPhone
    val pictures = Pictures(store, connection, key)

    private val _project = MutableStateFlow<Project?>(null)
    /** Null until it has been read from storage. */
    val project: StateFlow<Project?> = _project.asStateFlow()
    val message = TextFieldState()
    private val _install = MutableStateFlow<InstallState>(InstallState.Idle)
    val install: StateFlow<InstallState> = _install.asStateFlow()

    private val _addingPhotos = MutableStateFlow(false)
    val addingPhotos: StateFlow<Boolean> = _addingPhotos.asStateFlow()
    private val _photoProblem = MutableStateFlow<String?>(null)
    val photoProblem: StateFlow<String?> = _photoProblem.asStateFlow()

    private val _storageFailed = MutableStateFlow(false)
    /** True once something could not be written. What is on the screen may then be newer than what is kept. */
    val storageFailed: StateFlow<Boolean> = _storageFailed.asStateFlow()
    private val onFailure = CoroutineExceptionHandler { _, problem ->
        if (problem is IOException) _storageFailed.value = true else throw problem
    }
    private val saving = CoroutineScope(viewModelScope.coroutineContext + onFailure)

    init {
        saving.launch {
            message.putBack(store.read(key).draft.text)
            saving.launch { sync.run() }
            saving.launch { keepDraft() }
            store.project(key).collect { _project.value = it }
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
        _addingPhotos.value = true
        _photoProblem.value = null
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
                _photoProblem.value = when {
                    unreadable > 0 -> "Some photos couldn't be read, so they weren't added."
                    uris.size > room -> "Only $MAX_PHOTOS photos fit in one message."
                    else -> null
                }
            } finally {
                _addingPhotos.value = false
            }
        }
    }

    fun removePhoto(name: String) {
        _photoProblem.value = null
        saving.launch { store.update(key) { it.copy(draft = it.draft.copy(photos = it.draft.photos - name)) } }
    }

    /**
     * Only ever called by the Send button.
     *
     * @param about what the person was looking at.
     * @param onTaken called once the words are kept for sending.
     */
    fun send(about: About? = null, onTaken: () -> Unit = {}) {
        if (addingPhotos.value) return
        _photoProblem.value = null
        val text = message.text.toString().trim().take(MAX_TEXT)
        if (text.isEmpty()) return
        saving.launch {
            var taken = false
            store.update(key) { project ->
                taken = Conversation(project).canWrite
                if (!taken) project else project.add(Action.Say(text, project.draft.photos, about))
                    .copy(draft = Draft(), firstWords = project.firstWords.ifEmpty { text.take(200) })
            }
            if (taken) {
                message.setTextAndPlaceCursorAtEnd("")
                onTaken()
            }
        }
    }

    /** Sends one of the designer's own ideas, which the person tapped. What is in the message field stays there. */
    fun ask(idea: String, about: About?) = act { project ->
        project.takeIf { Conversation(it).canWrite }?.add(Action.Say(idea.take(MAX_TEXT), about = about))
    }

    /** Asks for the check before the build. */
    fun finish(version: String) = act { project ->
        project.takeIf { Conversation(it).canFinish }?.add(Action.AskToBuild(version))
    }

    /** Stops following the project, because another screen does from now on. */
    fun rest() {
        resting = true
        viewModelScope.coroutineContext.cancelChildren()
    }

    private var resting = false

    fun choose(event: OpensChoice, choice: String) = act { project ->
        project.takeIf { Conversation(it).open?.id == event.id }?.add(Action.Choose(event.id, choice))?.let {
            when {
                event is BuilderEvent.Preview && choice == BuilderEvent.Preview.APPROVE -> {
                    direct.approved(event)
                    it.copy(approved = it.approved + event.id)
                }
                // The one moment of a build that this phone knows for itself.
                event is BuilderEvent.Proposal && choice == BuilderEvent.Proposal.BUILD -> it.copy(
                    buildStarted = System.currentTimeMillis(),
                )
                else -> it
            }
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

    private val direct = DirectInstall()

    /** The apps from somewhere else that the person agreed to replace in this chat. */
    private val replacing = ConcurrentHashMap.newKeySet<String>()

    /**
     * Something arrived from the builder. If it is the app that the person approved in this chat a moment ago, the
     * platform's question opens at once, as if they had tapped Install. In every other case the card with its button waits.
     *
     * @param inFront true while this chat is what the person looks at.
     */
    fun arrived(inFront: Boolean) {
        val ready = project.value?.let { direct.opens(it, inFront) } ?: return
        install(ready)
    }

    /**
     * The person tapped Install. The platform then checks the package and asks them itself. Goes on when they
     * leave this screen, because the platform's screen covers it.
     *
     * @param replace true once the person was told that this replaces an app from somewhere else.
     */
    fun install(ready: BuilderEvent.Ready, replace: Boolean = false) {
        if (install.value is InstallState.Fetching || install.value is InstallState.Asking) return
        _install.value = InstallState.Fetching
        studio.scope.launch {
            _install.value = try {
                fetchAndInstall(ready, replace)
            } catch (_: BuilderProblem) {
                InstallState.Failed(
                    if (isOnPhone) "Couldn't get the demo app. Nothing was installed."
                    else "Couldn't get the app from your computer. Nothing was installed.",
                )
            } catch (_: IOException) {
                InstallState.Failed("This phone couldn't save the app. Free some space, then try again.")
            }
        }
    }

    private suspend fun fetchAndInstall(ready: BuilderEvent.Ready, replace: Boolean): InstallState {
        val project = store.read(key)
        beforeInstall(project, ready, there = null, replace)?.let { return it }
        // No answer is not the same as "not installed", which would skip the warning below.
        val answer = askPlatform { Result.success(studio.installer.installed(ready.appId)) }
            ?: return InstallState.Failed("MiniApps didn't answer. Nothing was installed.")
        // Someone who agreed to replace it is not asked again when the platform then says no for another reason.
        if (replace) replacing += ready.appId
        val before = beforeInstall(project, ready, answer.getOrNull(), replace = ready.appId in replacing)
        // Kept with the chat, so that the list of chats and a later visit say the same as this card.
        val there = (before as? InstallState.AlreadyThere)?.app
        store.update(key) { it.copy(elsewhere = there) }
        before?.let { return it }

        if (!isFileId(ready.file.fileId)) throw BuilderProblem.Unreachable("Not a file")
        val bytes = store.file(key, ready.file.fileId) { download(ready.file) }
        store.update(key) { it.copy(handedOver = HandedOver(ready.appId, ready.version)) }
        _install.value = InstallState.Asking
        val app = finishedApp(ready, bytes)
        return when (val outcome = askPlatform { studio.installer.install(app) }) {
            is InstallOutcome.Installed -> {
                store.update(key) { it.copy(installed = outcome.app, handedOver = null, elsewhere = null) }
                InstallState.Done(outcome.assistantAccessTurnedOff)
            }
            is InstallOutcome.Declined -> {
                store.update(key) { it.copy(handedOver = null) }
                InstallState.Idle
            }
            is InstallOutcome.Refused -> {
                store.update(key) { it.copy(handedOver = null) }
                InstallState.Failed(outcome.reason)
            }
            // What was handed over stays noted, so that it is recognised if it did arrive.
            null -> {
                askPlatform { studio.refreshInstalled() }
                if (store.read(key).handedOver == null) InstallState.Idle
                else InstallState.Failed("MiniApps didn't answer. Check Home before you try again.")
            }
        }
    }

    fun openApp() {
        val app = project.value?.installed ?: return
        viewModelScope.launch {
            val opened = askPlatform { studio.installer.open(app.packageId) }
            // It may have been removed. The project then offers to install it again.
            if (opened == false) askPlatform { studio.refreshInstalled() }
            if (opened == null) _install.value = InstallState.Failed("MiniApps didn't answer. Try again.")
        }
    }

    /** Opens the app that is already on this phone, which this chat may not have installed. */
    fun openThere(app: InstalledApp) {
        viewModelScope.launch {
            if (!openOther(app.packageId)) _install.value = InstallState.Failed("MiniApps couldn't open it. Try again.")
        }
    }

    /**
     * The demo's app, when it is on this phone already in the version that the demo would build after [proposal], or in
     * a newer one. The platform would refuse to install over it, so the build would change nothing. Null in every other
     * case, also when the platform doesn't answer.
     */
    suspend fun builtAlready(proposal: BuilderEvent.Proposal): InstalledApp? {
        val next = project.value?.let { demoVersion(it, proposal, isOnPhone) } ?: return null
        return askPlatform { studio.installer.installed(ScriptedBuilder.APP_ID) }?.takeIf { it.version >= next }
    }

    /** Which of these are on this phone. One that the platform doesn't answer for counts as not there. */
    suspend fun onPhone(packageIds: List<String>): Set<String> =
        packageIds.filter { askPlatform { studio.installer.installed(it) } != null }.toSet()

    /** Opens an app that this project didn't make. Returns false when that failed. */
    suspend fun openOther(packageId: String): Boolean = askPlatform { studio.installer.open(packageId) } == true

    /** Null when it failed. The platform runs in another process, so anything can go wrong on the way. */
    private suspend fun <T> askPlatform(call: suspend () -> T): T? = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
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

    override fun onCleared() {
        if (resting) return
        val text = message.text.toString()
        studio.scope.launch(onFailure) {
            // The last words may not have been saved yet.
            if (project.value != null) saveText(text)
            withTimeoutOrNull(FOLLOWS_FOR) { sync.followRest() }
        }
    }

    private companion object {
        const val MAX_PACKAGE_BYTES = 10L * 1024 * 1024

        /** A little longer than the builder's own limit for one build. */
        val FOLLOWS_FOR = 25.minutes
    }
}
