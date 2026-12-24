package dev.miniapp.platform

import dev.miniapp.platform.playground.ReadyApps
import android.app.Application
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
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import dev.miniapp.platform.web.HiddenPageExecutor
import javax.inject.Inject
import javax.inject.Singleton

@HiltAndroidApp
class PlatformApp : Application() {
    // From the start, because notices from before a restart have to follow what is undone in the history.
    @Inject lateinit var notices: ChangeNotices
}

object PhoneClock : Clock {
    override fun wallMillis() = System.currentTimeMillis()
    override fun monotonicMillis() = SystemClock.elapsedRealtime()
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
    fun gateway(store: RoomStore, files: DiskAppFiles, executor: HiddenPageExecutor): Gateway =
        Gateway(store, files, executor, PhoneClock)

    @Provides
    fun installer(store: RoomStore, gateway: Gateway, reader: PackageReader, newApps: NewApps): Installer =
        Installer(store, gateway, reader, PhoneClock, newApps)

    // One instance, because the screen that installs for Studio tells the homepage.
    @Provides
    @Singleton
    fun newApps(@ApplicationContext context: Context) = NewApps(NewApps.Preferences(context))

    @Provides
    @Singleton
    fun readyApps(@ApplicationContext context: Context, reader: PackageReader) = ReadyApps(reader, ReadyApps.Assets(context))

    @Provides
    fun packageReader(): PackageReader = PackageReader(
        BuildConfig.TRUSTED_KEYS.split(',').filter { it.isNotEmpty() }.map { Base64.decode(it, Base64.DEFAULT) },
    )
}
