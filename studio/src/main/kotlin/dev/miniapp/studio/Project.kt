package dev.miniapp.studio

import dev.miniapp.studio.connection.About
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.Progress
import dev.miniapp.studio.connection.ContractJson
import dev.miniapp.studio.connection.isFileId
import dev.miniapp.studio.connection.replaceWith
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One app that is being made or changed, with everything the phone knows about it. */
@Serializable
internal data class Project(
    /** Made on the phone, because a project starts here before the builder knows about it. */
    val key: String,
    val serverId: String? = null,
    val updatedAt: Long = 0,
    /** The first thing the person wrote, which names the project until an app is installed. */
    val firstWords: String = "",
    val events: List<BuilderEvent> = emptyList(),
    /** The number of the last event received, whether or not it is still in [events]. */
    val lastEventId: Int = 0,
    /** True when the builder was a stand-in the last time it answered. */
    val scripted: Boolean = false,
    /** The last event that a stand-in wrote. */
    val scriptedUpTo: Int = 0,
    /** What the person did that the builder has not confirmed yet, oldest first. */
    val outbox: List<Outgoing> = emptyList(),
    val draft: Draft = Draft(),
    /** What the builder didn't take, until it is back in the message field. */
    val returned: Draft? = null,
    /** The app from this project that is on the phone. */
    val installed: InstalledApp? = null,
    /**
     * The app of the same name that the platform had when this chat last asked, and that this chat didn't install. While
     * it is the version made here or a newer one, there is nothing to install, and the list of chats says so too.
     */
    val elsewhere: InstalledApp? = null,
    /** What the platform was asked to install, until it is known what became of it. */
    val handedOver: HandedOver? = null,
    /** The previews that the person approved on this phone. The builder's own word for it is not enough. */
    val approved: Set<Int> = emptySet(),
    /** True when the builder no longer has this project. */
    val gone: Boolean = false,
    /**
     * What the builder said it was doing in the work that is going on, oldest first and in its own words. The last one
     * is what it does now. Kept here, because [events] holds only the newest progress line.
     */
    val steps: List<String> = emptyList(),
    /** When the person asked on this phone for the build that is going on. Null for one that didn't start here. */
    val buildStarted: Long? = null,
) {
    /** Nothing was sent for it yet, so it is still only an idea in the message field. */
    val isUnsent get() = serverId == null && outbox.isEmpty()

    val isEmpty get() = serverId == null && outbox.isEmpty() && draft.isEmpty && returned == null

    /** True when [ready] is what the person approved here, and changes no other app than this project's own. */
    fun allows(ready: BuilderEvent.Ready): Boolean {
        // A newer preview, even of the same version, needs its own approval.
        val preview = events.filterIsInstance<BuilderEvent.Preview>().lastOrNull { it.id < ready.id }
        return preview != null && preview.id in approved && preview.version == ready.version &&
            (installed == null || installed.packageId == ready.appId)
    }

    /** What is really on the phone, which can differ from what this project last heard. Only [answers] count. */
    fun withInstalled(answers: Map<String, InstalledApp?>): Project {
        val arrived = handedOver?.let { answers[it.packageId] }?.takeIf { it.version == handedOver.version }
        if (arrived != null) return copy(installed = arrived, handedOver = null, elsewhere = null)
        val there = if (elsewhere != null && elsewhere.packageId in answers) answers[elsewhere.packageId] else elsewhere
        return if (installed == null || installed.packageId !in answers) copy(elsewhere = there)
        else copy(installed = answers[installed.packageId], elsewhere = there)
    }

    /** What is on the phone instead of [ready], which would be refused: the same version or a newer one, from somewhere else. */
    fun alreadyThere(ready: BuilderEvent.Ready): InstalledApp? =
        elsewhere?.takeIf { it.packageId == ready.appId && it.version >= ready.version }

    /** Adds the next event. Old progress lines go, because only the newest says what is happening now. */
    fun receive(event: BuilderEvent) = copy(
        events = events.filterNot { it is Progress } + event,
        steps = when {
            event is Progress ->
                if (steps.lastOrNull() == event.text) steps else (steps + event.text.take(MAX_STEP)).takeLast(MAX_STEPS)
            event.endsWork -> emptyList()
            else -> steps
        },
        buildStarted = buildStarted.takeUnless { event.endsBuild },
        lastEventId = event.id,
        scriptedUpTo = if (scripted) event.id else scriptedUpTo,
        outbox = outbox.filterNot { it.shownBy != null && it.shownBy <= event.id },
    )
}

/** True for what ends a stretch of work or begins the next one: the person's own words and choices, and whatever waits for them. */
private val BuilderEvent.endsWork
    get() = yourTurn || when (this) {
        is BuilderEvent.OpensChoice, is BuilderEvent.Answered, is BuilderEvent.Draft, is BuilderEvent.Ready,
        is BuilderEvent.Stopped,
        -> true
        is BuilderEvent.Said -> from == BuilderEvent.Speaker.PERSON
        else -> false
    }

/** True once a build is over, or another one is asked about. */
private val BuilderEvent.endsBuild
    get() = this is BuilderEvent.Proposal || this is BuilderEvent.Preview || this is BuilderEvent.Ready ||
        this is BuilderEvent.Stopped

private const val MAX_STEPS = 30
private const val MAX_STEP = 300

@Serializable
internal data class Draft(val text: String = "", val photos: List<String> = emptyList()) {
    val isEmpty get() = text.isBlank() && photos.isEmpty()
}

@Serializable
internal data class HandedOver(val packageId: String, val version: Int)

/** Something the person did. The number stays the same however often it is sent, so it is done once. */
@Serializable
internal data class Outgoing(
    val requestId: String,
    val action: Action,
    /** Set once the builder has it: the event that shows it in the conversation. */
    val shownBy: Int? = null,
)

@Serializable
internal sealed interface Action {
    @Serializable
    @SerialName("say")
    data class Say(val text: String, val photos: List<String> = emptyList(), val about: About? = null) : Action

    /** Asks for the check before the build. It builds nothing. */
    @Serializable
    @SerialName("askToBuild")
    data class AskToBuild(val version: String) : Action

    @Serializable
    @SerialName("choose")
    data class Choose(val eventId: Int, val choice: String) : Action

    @Serializable
    @SerialName("cancel")
    data object Cancel : Action
}

/**
 * Keeps projects on the phone, one folder each. A change is on storage before anyone sees it, so nothing that
 * was shown can be lost.
 */
internal class ProjectStore(private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()
    /** One for each file that was asked for. A picture is often wanted large and small at the same moment. */
    private val loading = ConcurrentHashMap<File, Mutex>()
    private val projects = MutableStateFlow<Map<String, Project>?>(null)

    /** Removed since this app started. A key is never used twice, so nothing else is kept out by it. */
    private val removed = ConcurrentHashMap.newKeySet<String>()

    /** Newest change first. */
    val all: Flow<List<Project>> = projects.filterNotNull()
        .map { all -> all.values.sortedByDescending { it.updatedAt } }
        .onStart { load() }

    /** An empty project if there is none with this key yet. */
    fun project(key: String): Flow<Project> = projects.filterNotNull()
        .map { it[key] ?: Project(key) }
        .onStart { load() }
        .distinctUntilChanged()

    suspend fun read(key: String): Project = project(key).first()

    suspend fun update(key: String, change: (Project) -> Project): Project = lock.withLock {
        // Work that was still following it must not bring it back.
        if (key in removed) return@withLock Project(key)
        val all = loaded()
        val before = all[key] ?: Project(key)
        val after = change(before)
        if (after == before) return@withLock before
        val saved = after.copy(updatedAt = now())
        withContext(Dispatchers.IO) {
            if (saved.isEmpty) {
                folder(key).deleteRecursively()
            } else {
                folder(key).mkdirs()
                file(key).replaceWith(ContractJson.encodeToString(saved).encodeToByteArray())
                removeOldPhotos(saved)
            }
            // In here, so that whoever is cancelled meanwhile can't leave the phone with something newer than this.
            projects.value = if (saved.isEmpty) all - key else all + (key to saved)
        }
        saved
    }

    /**
     * Takes the project off this phone, with its words, photos and pictures. An app that was installed from it stays,
     * and so does whatever the builder keeps of it.
     */
    suspend fun remove(key: String) = lock.withLock {
        val all = loaded()
        // All of it in one piece, as in [update].
        withContext(Dispatchers.IO) {
            // Marked first, so that nothing still following it writes into the folder while it goes.
            removed += key
            val gone = folder(key).deleteRecursively() || !folder(key).exists()
            if (!gone) {
                removed -= key
                throw IOException("Couldn't remove $key")
            }
            projects.value = all - key
        }
    }

    suspend fun addPhoto(key: String, jpeg: ByteArray): String = withContext(Dispatchers.IO) {
        val name = "${UUID.randomUUID()}.jpg"
        if (key !in removed) {
            folder(key).mkdirs()
            photo(key, name).replaceWith(jpeg)
            if (key in removed) folder(key).deleteRecursively()
        }
        name
    }

    fun photo(key: String, name: String): File {
        require(photoName.matches(name))
        return File(folder(key), name)
    }

    /** A file from the builder, kept after the first time. The bytes were checked by whoever loaded them. */
    suspend fun file(key: String, fileId: String, load: suspend () -> ByteArray): ByteArray {
        require(isFileId(fileId))
        if (key in removed) return load()
        val kept = File(folder(key), fileId)
        return loading.getOrPut(kept) { Mutex() }.withLock {
            withContext(Dispatchers.IO) { if (kept.exists()) kept.readBytes() else null } ?: load().also { bytes ->
                withContext(Dispatchers.IO) {
                    if (key in removed) return@withContext
                    folder(key).mkdirs()
                    kept.replaceWith(bytes)
                    // Removed while this was written: nothing of it stays.
                    if (key in removed) folder(key).deleteRecursively()
                }
            }
        }
    }

    private suspend fun load() {
        lock.withLock { loaded() }
    }

    private suspend fun loaded(): Map<String, Project> = projects.value ?: withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().mapNotNull { folder ->
            try {
                ContractJson.decodeFromString<Project>(File(folder, PROJECT).readText()).takeIf {
                    it.key == folder.name
                }
            } catch (_: IOException) {
                null // Closed before anything was written.
            } catch (_: IllegalArgumentException) {
                null // Not readable. The folder stays, in case a later version can read it.
            }
        }.associateBy { it.key }
    }.also { projects.value = it }

    private fun removeOldPhotos(project: Project) {
        val used = project.draft.photos + project.returned?.photos.orEmpty() + project.outbox.flatMap {
            (it.action as? Action.Say)?.photos.orEmpty()
        }
        val old = System.currentTimeMillis() - PHOTO_GRACE_MILLIS
        folder(project.key).listFiles { file -> photoName.matches(file.name) && file.name !in used }.orEmpty()
            // A photo is written just before it is added to the draft.
            .filter { it.lastModified() < old }
            .forEach { it.delete() }
    }

    private fun folder(key: String): File {
        require(projectKey.matches(key))
        return File(root, key)
    }

    private fun file(key: String) = File(folder(key), PROJECT)

    companion object {
        private const val DEMO = "demo-"
        private const val PROJECT = "project.json"
        private const val PHOTO_GRACE_MILLIS = 10 * 60_000L
        private val projectKey = Regex("($DEMO)?[0-9a-f-]{36}")
        private val photoName = Regex("[0-9a-f-]{36}\\.jpg")

        fun newKey(demo: Boolean = false): String = (if (demo) DEMO else "") + UUID.randomUUID()

        /** Part of the key, so that a project can never move to another builder. */
        fun isDemo(key: String) = key.startsWith(DEMO)
    }
}
