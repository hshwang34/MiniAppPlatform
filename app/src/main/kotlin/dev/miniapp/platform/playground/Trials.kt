package dev.miniapp.platform.playground

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.catalog.Catalog
import dev.miniapp.core.AppSession
import dev.miniapp.core.Gateway
import dev.miniapp.core.VerifiedPackage
import dev.miniapp.platform.PhoneClock
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.logQuietly
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs an app before it is installed. It gets a gateway of its own whose database is only in memory, so it can't
 * reach anything that is saved, the assistant can't reach it, and nothing is left when it closes.
 */
@Singleton
class Trials @Inject constructor(
    @ApplicationContext private val context: Context,
    @DoorScope private val scope: CoroutineScope,
    private val catalog: Catalog,
) {
    private val root = File(context.filesDir, "trials")
    private val first = Mutex()
    private var cleaned = false

    class Trial(val session: AppSession, val folder: File, val close: () -> Unit)

    suspend fun start(pkg: VerifiedPackage): Trial {
        // A trial can be cut off when Android stops the platform.
        first.withLock {
            if (!cleaned) withContext(Dispatchers.IO) { root.deleteRecursively() }
            cleaned = true
        }
        val database = Room.inMemoryDatabaseBuilder<PlatformDatabase>(context).setDriver(BundledSQLiteDriver()).build()
        var folder: File? = null
        fun clean() {
            // Even if the screen that asked for the trial is gone.
            scope.launch(Dispatchers.IO) {
                database.close()
                folder?.deleteRecursively()
            }
        }
        try {
            val files = DiskAppFiles(root)
            val gateway = Gateway(
                RoomStore(database),
                files,
                { error("The assistant can't use an app that is only tried") },
                PhoneClock,
                outside = trialOutside(scope, catalog),
                report = ::logQuietly,
            )
            val app = gateway.installForTrial(pkg)
            folder = files.folder(app).parentFile
            val session = gateway.openScreen(app.appId)
            return Trial(session, files.folder(app)) {
                session.close()
                clean()
            }
        } catch (e: Throwable) {
            clean()
            throw e
        }
    }
}
