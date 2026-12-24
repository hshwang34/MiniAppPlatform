package dev.miniapp.platform

import dev.miniapp.platform.playground.ReadyApps
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import android.util.Base64
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.PackageReader
import dev.miniapp.harness.search.VectorStore
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.KeptForApps
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import dev.miniapp.platform.install.Remover
import dev.miniapp.platform.web.HiddenPageExecutor
import dev.miniapp.platform.web.MiniAppPage
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltAndroidApp
class PlatformApp : Application() {
    // From the start, because notices from before a restart have to follow what is undone in the history.
    @Inject lateinit var notices: ChangeNotices
    @Inject lateinit var remover: Remover
    @Inject @DoorScope lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        scope.launch { remover.finish() }
    }
}

object PhoneClock : Clock {
    override fun wallMillis() = System.currentTimeMillis()
    override fun monotonicMillis() = SystemClock.elapsedRealtime()
}

/** A page that is open can only do so while the process runs, so there is nothing to find after a start. */
private object OpenPages : KeptForApps {
    override suspend fun appIds() = emptySet<String>()
    override suspend fun forget(appId: String) = withContext(Dispatchers.Main) { MiniAppPage.forget(appId) }
}

@Module
@InstallIn(SingletonComponent::class)
object PlatformModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): PlatformDatabase =
        Room.databaseBuilder<PlatformDatabase>(context, "platform.db")
            .setDriver(BundledSQLiteDriver())
            .build()

    // One instance, because it holds the changes waiting for confirmation.
    @Provides
    @Singleton
    fun gateway(
        @ApplicationContext context: Context, store: RoomStore, files: DiskAppFiles, executor: HiddenPageExecutor,
    ): Gateway {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return Gateway(store, files, executor, PhoneClock, isLocked = { keyguard.isKeyguardLocked })
    }

    @Provides
    fun installer(store: RoomStore, gateway: Gateway, reader: PackageReader, newApps: NewApps): Installer =
        Installer(store, gateway, reader, PhoneClock, newApps)

    // One instance, because the screen that installs for Studio tells the homepage.
    @Provides
    @Singleton
    fun newApps(@ApplicationContext context: Context) = NewApps(NewApps.Preferences(context))

    @Provides
    @Singleton
    fun remover(
        @ApplicationContext context: Context, gateway: Gateway, searchWords: VectorStore, pictures: LastScreens,
    ): Remover = Remover(gateway, searchWords, listOf(pictures, Shortcuts.Icons(context), OpenPages))

    @Provides
    @Singleton
    fun readyApps(@ApplicationContext context: Context, reader: PackageReader) = ReadyApps(reader, ReadyApps.Assets(context))

    @Provides
    fun packageReader(): PackageReader = PackageReader(
        BuildConfig.TRUSTED_KEYS.split(',').filter { it.isNotEmpty() }.map { Base64.decode(it, Base64.DEFAULT) },
    )
}
