package dev.miniapp.companion

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import androidx.core.content.FileProvider
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp
import dev.miniapp.studio.door.IStudioDoor
import dev.miniapp.studio.door.StudioAnswer
import dev.miniapp.studio.door.KnownApp
import dev.miniapp.studio.door.StudioDoor
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException

/** Why the platform can't be asked. [sentence] is for the person. */
enum class PlatformProblem(val sentence: String) {
    MISSING("Install the MiniApps app to use Studio."),
    OUTDATED("Update MiniApps and MiniApps Assistant to the same version."),
    OTHER_SIGNER("The MiniApps app on this phone comes from someone else, so it can't be used with this one."),
    STOPPED("MiniApps didn't answer. Look at your apps before you try again."),
}

class PlatformAway(val problem: PlatformProblem, cause: Throwable? = null) : Exception(problem.sentence, cause)

/** The screen that Studio is on. Android tells the platform which app waits for an answer only through a screen. */
interface StudioScreen {
    fun startForAnswer(intent: Intent)
    fun start(intent: PendingIntent)
}

/** All that Studio can ask of the platform. Every call throws [PlatformAway] when there is no answer. */
class PlatformLink(private val context: Context) {
    private val installing = Mutex()
    private val folder = File(context.cacheDir, "packages")
    @Volatile private var screen: StudioScreen? = null
    @Volatile private var waiting: CompletableDeferred<StudioAnswer>? = null

    fun attach(screen: StudioScreen) {
        this.screen = screen
    }

    /** @param forGood false when Android is about to make the same screen again, which then gets the answer. */
    fun detach(screen: StudioScreen, forGood: Boolean) {
        if (this.screen !== screen) return
        this.screen = null
        if (forGood) waiting?.completeExceptionally(PlatformAway(PlatformProblem.STOPPED))
    }

    /** Null when all is well. */
    suspend fun problem(): PlatformProblem? = try {
        ask { }
        null
    } catch (e: PlatformAway) {
        e.problem
    }

    suspend fun installed(packageId: String): KnownApp? =
        ask { it.installed(packageId) }?.let { Door.json.decodeFromString<KnownApp>(it) }

    /**
     * Hands the package over and waits while the platform checks it and asks the person. When this throws, it
     * isn't known what happened, so ask [installed].
     */
    suspend fun install(packageId: String, version: Int, bytes: ByteArray, remix: Boolean = false): StudioAnswer = installing.withLock {
        ask { } // Nothing is written or sent for a platform that can't be trusted or won't understand.
        val file = withContext(Dispatchers.IO) {
            // One may be left from a time when this app was stopped.
            folder.listFiles()?.forEach(File::delete)
            folder.mkdirs()
            File(folder, "${UUID.randomUUID()}.miniapp").apply { writeBytes(bytes) }
        }
        val answer = CompletableDeferred<StudioAnswer>()
        waiting = answer
        try {
            val link = FileProvider.getUriForFile(context, StudioDoor.PACKAGES_AUTHORITY, file)
            val intent = Intent().setClassName(Door.PLATFORM_PACKAGE, StudioDoor.INSTALL_CLASS)
                .setData(link)
                // Ends when the platform's screen closes.
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(StudioDoor.EXTRA_PACKAGE_ID, packageId)
                .putExtra(StudioDoor.EXTRA_VERSION, version)
                // Only ever added. Without it the platform takes the app for the person's own.
                .apply { if (remix) putExtra(StudioDoor.EXTRA_REMIX, true) }
            onScreen { it.startForAnswer(intent) }
            answer.await()
        } finally {
            waiting = null
            file.delete()
        }
    }

    /** @param answer null when the platform's screen closed without one. */
    fun answered(answer: String?) {
        val read = try {
            answer?.let { Door.json.decodeFromString<StudioAnswer>(it) }
        } catch (_: SerializationException) {
            null
        }
        if (read != null) waiting?.complete(read)
        else waiting?.completeExceptionally(PlatformAway(PlatformProblem.STOPPED))
    }

    /** Opens a mini-app in the platform. False when it isn't there. */
    suspend fun open(packageId: String): Boolean {
        val opening = ask { it.open(packageId) } ?: return false
        onScreen { it.start(opening) }
        return true
    }

    private suspend fun onScreen(block: (StudioScreen) -> Unit) = withContext(Dispatchers.Main.immediate) {
        val here = screen ?: throw PlatformAway(PlatformProblem.STOPPED)
        try {
            block(here)
        } catch (e: ActivityNotFoundException) {
            throw PlatformAway(PlatformProblem.OUTDATED, e)
        } catch (e: SecurityException) {
            throw PlatformAway(PlatformProblem.OUTDATED, e)
        } catch (e: PendingIntent.CanceledException) {
            throw PlatformAway(PlatformProblem.STOPPED, e)
        }
    }

    private suspend fun <T> ask(block: (IStudioDoor) -> T): T {
        when (OtherApp.find(context, Door.PLATFORM_PACKAGE)) {
            OtherApp.TRUSTED -> Unit
            OtherApp.MISSING -> throw PlatformAway(PlatformProblem.MISSING)
            OtherApp.OTHER_SIGNER -> throw PlatformAway(PlatformProblem.OTHER_SIGNER)
        }
        val connected = CompletableDeferred<IBinder?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { connected.complete(service) }
            override fun onServiceDisconnected(name: ComponentName) = Unit
            override fun onNullBinding(name: ComponentName) { connected.complete(null) }
            override fun onBindingDied(name: ComponentName) { connected.complete(null) }
        }
        val service = Intent().setClassName(Door.PLATFORM_PACKAGE, StudioDoor.SERVICE_CLASS)
        try {
            val found = try {
                context.bindService(service, connection, Context.BIND_AUTO_CREATE)
            } catch (_: SecurityException) {
                false
            }
            // It is there and it is ours, but it has no such service yet.
            if (!found) throw PlatformAway(PlatformProblem.OUTDATED)
            val door = withTimeoutOrNull(ANSWER_MILLIS) { connected.await() }?.let(IStudioDoor.Stub::asInterface)
                ?: throw PlatformAway(PlatformProblem.STOPPED)
            return withContext(Dispatchers.IO) {
                try {
                    if (door.version() != StudioDoor.VERSION) throw PlatformAway(PlatformProblem.OUTDATED)
                    block(door)
                } catch (e: RemoteException) {
                    throw PlatformAway(PlatformProblem.STOPPED, e)
                } catch (e: SecurityException) {
                    throw PlatformAway(PlatformProblem.OUTDATED, e)
                }
            }
        } finally {
            // Also needed when nothing was found.
            context.unbindService(connection)
        }
    }

    private companion object {
        const val ANSWER_MILLIS = 10_000L
    }
}
