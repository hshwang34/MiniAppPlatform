package dev.miniapp.studio

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.miniapp.studio.connection.BuilderConnection
import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.ScriptedBuilder
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * What the platform does for Studio, which runs in another process. The signature check, the package rules, the
 * question to the person and installing all belong to the platform. Studio only hands over a package and hears
 * what became of it.
 */
interface AppInstaller {
    /**
     * Only about one app, so that Studio never learns which others a person has.
     *
     * @return null when it isn't on this phone. Throws when the platform can't be asked right now.
     */
    suspend fun installed(packageId: String): InstalledApp?

    /**
     * Has the platform check the package and ask the person, and waits for the answer. The platform must refuse
     * a package that is not [FinishedApp.packageId] in [FinishedApp.version].
     *
     * Throws only when it isn't known what happened, for example because the platform stopped. Studio then asks
     * [installed].
     */
    suspend fun install(app: FinishedApp): InstallOutcome

    /** Opens it in the platform. Returns false when it isn't there. Throws when the platform can't be asked. */
    suspend fun open(packageId: String): Boolean

    /** Tells the platform which app is still being made, or that there is none, for its tile on Home. */
    suspend fun unfinished(app: Unfinished?) = Unit
}

/** An app that is still being made. The [key] leads back to its chat, see [Studio.goOn]. */
data class Unfinished(val key: String, val name: String)

/**
 * What Home shows as a draft: the newest new app that was never finished. A finished one is on Home as itself, and one
 * that the person removed from there must not come back as a draft.
 *
 * @receiver newest change first.
 */
internal fun List<Project>.unfinished(): Unfinished? = find {
    it.installed == null && it.isUnderWay && it.events.none { event -> event is BuilderEvent.Ready }
}?.let { Unfinished(it.key, it.title) }

/**
 * @param packageId and [version] are what the person approved in Studio. The package itself is unchecked.
 * @param remix true when it was made from someone else's app. The platform then asks about its addresses in the
 * words for an app that someone else made.
 */
class FinishedApp(val packageId: String, val version: Int, val bytes: ByteArray, val remix: Boolean = false)

/** What is handed to the platform for a finished app. A remix keeps its mark on the way. */
internal fun finishedApp(ready: BuilderEvent.Ready, bytes: ByteArray) =
    FinishedApp(ready.appId, ready.version, bytes, remix = ready.remix)

/** As the platform knows it from a checked package. */
@Serializable
data class InstalledApp(val packageId: String, val name: String, val version: Int)

sealed interface InstallOutcome {
    data class Installed(val app: InstalledApp, val assistantAccessTurnedOff: Boolean) : InstallOutcome

    /** The person said no, or left the platform's screen. */
    data object Declined : InstallOutcome

    /** @param reason the platform's own sentence for the person. */
    data class Refused(val reason: String) : InstallOutcome
}

/**
 * Everything Studio needs. Keep one for the whole app.
 *
 * @param folder private storage for projects.
 * @param pairing the way to the builder on the person's computer, or null when this build has none.
 * @param demo a builder with prepared answers, or null. It is offered only while no computer is paired.
 */
class Studio(
    folder: File,
    internal val pairing: Pairing?,
    internal val demo: BuilderConnection?,
    internal val installer: AppInstaller,
) {
    internal val store = ProjectStore(File(folder, "projects"))

    /** Replaced in tests, which can't speak. */
    internal var dictation: (Context) -> Dictation = ::AndroidDictation

    /** An idea from the platform, until it is in a message field. Read it to show it, and [takeHanded] to use it. */
    internal val handed = MutableStateFlow<String?>(null)

    /**
     * Shows the start screen with [words] in its message field. Nothing is sent: that takes the person's own tap. Words
     * that they are already writing stay, and these are then only offered.
     */
    fun suggest(words: String) {
        handed.value = handedWords(words) ?: return
        toStart.tryEmit(Unit)
    }

    /**
     * The idea that waits, for whoever puts it into a message field. It is given out once: after this, nothing waits, so
     * the same words can't end up in a second chat.
     */
    internal fun takeHanded(): String? = handed.getAndUpdate { null }

    /** The words could not be kept where they were meant to go, so they wait again, unless newer ones came meanwhile. */
    internal fun handBack(words: String) {
        handed.compareAndSet(null, words)
    }

    /** The person left Studio for good without using the idea that waited. It does not come back the next time. */
    fun forgetSuggestion() {
        handed.value = null
    }

    internal val toStart = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * The person chose Change for an app on Home. The chat it was made in opens, with nothing typed and nothing sent.
     * An app that was not made in a chat on this phone has none: the start screen says so, see [noChat].
     */
    fun change(packageId: String, name: String) {
        deciding = true
        toChange.trySend(InstalledApp(packageId, name, 0))
    }

    /** Kept until the screen is there to hear it. Only the newest counts. */
    internal val toChange = Channel<InstalledApp>(Channel.CONFLATED)

    /** The person tapped the draft on Home. Its chat opens. Words that were never sent are on the start screen already. */
    fun goOn(key: String) {
        deciding = true
        toGoOn.trySend(key)
    }

    /** Kept until the screen is there to hear it. Only the newest counts. */
    internal val toGoOn = Channel<String>(Channel.CONFLATED)

    /**
     * Keeps the draft on Home right for as long as this process lives, also while a chat goes on after its screen is
     * gone. Starts once.
     */
    internal val telling: Job by lazy {
        scope.launch {
            store.all.map { it.unfinished() }.distinctUntilChanged().collectLatest { app ->
                // Not with every letter that is typed.
                delay(TELL_AFTER)
                try {
                    installer.unfinished(app)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The platform can't be asked. It is told with the next change.
                }
            }
        }
    }

    /** The name of an app that was to be changed and has no chat here, until the person has read it or moved on. */
    internal val noChat = MutableStateFlow<String?>(null)

    /**
     * The person asked for Make again while Studio was still open on a chat. A chat that is under way stays as they
     * left it. One whose app is finished and installed gives way to the start screen, where the next app begins.
     */
    fun again() {
        deciding = true
        asked.trySend(Unit)
    }

    /**
     * True from the moment Make was asked for again until it is known which screen answers. Nothing is drawn in between,
     * so the chat that gives way is not seen once more on the way to the start.
     */
    internal var deciding by mutableStateOf(false)

    /**
     * False while the platform is being asked which apps are still on this phone. The list of what was made waits for
     * the answer, so that it never shows an app that was removed.
     */
    internal val installedKnown = MutableStateFlow(false)

    /** Kept until the screen is there to hear it, which it may not be yet when Android has just made it again. */
    internal val asked = Channel<Unit>(Channel.CONFLATED)

    /**
     * True while the chat in front has nothing left to do: its app is finished and installed. Someone who leaves it
     * finds the start screen when they come back.
     */
    @Volatile
    var chatIsOver = false
        internal set

    /**
     * Studio is no longer on the screen. A chat with nothing left to do gives way to the start right then, and not only
     * when the person comes back, so the chat is never seen once more on the way in. A chat that is under way stays.
     */
    fun left() {
        if (chatIsOver) leftOver.trySend(Unit)
    }

    internal val leftOver = Channel<Unit>(Channel.CONFLATED)

    /** True while it is not known yet which screen answers a new request for Make. See [again]. */
    val isDeciding get() = deciding

    /** For work that must finish after its screen is gone. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** A project stays with the builder that it was started with. */
    internal fun connection(projectKey: String) = if (ProjectStore.isDemo(projectKey)) demo else pairing?.connection

    /**
     * Apps can be installed or removed without Studio, and either app can stop while the platform installs.
     * Throws when the platform can't be asked.
     */
    internal suspend fun refreshInstalled() {
        for (project in store.all.first()) {
            val ids =
                setOfNotNull(project.installed?.packageId, project.handedOver?.packageId, project.elsewhere?.packageId)
            if (ids.isEmpty()) continue
            val answers = ids.associateWith { installer.installed(it) }
            store.update(project.key) { it.withInstalled(answers) }
        }
    }
}

/**
 * The builder with prepared answers. Null when this build has no packages for it, which are only in debug builds
 * made with a development key.
 */
fun demoBuilder(context: Context, folder: File): BuilderConnection? {
    fun open(version: Int) = context.assets.open("practice-$version.miniapp")
    try {
        open(1).close()
    } catch (_: IOException) {
        return null
    }
    return ScriptedBuilder(folder, { version ->
        try {
            open(version).use { it.readBytes() }
        } catch (_: IOException) {
            null
        }
    }, designs = true)
}

/** In milliseconds. */
private const val TELL_AFTER = 400L
