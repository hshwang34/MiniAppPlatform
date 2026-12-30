package dev.miniapp.platform

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import android.util.Base64
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.miniapp.assistant.HasPhoneDoor
import dev.miniapp.catalog.Catalog
import dev.miniapp.companion.OnlineParts
import dev.miniapp.core.Clock
import dev.miniapp.core.Gateway
import dev.miniapp.core.Outside
import dev.miniapp.core.PackageReader
import dev.miniapp.harness.search.VectorStore
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.assistant.DoorScope
import dev.miniapp.platform.assistant.PanelDoor
import dev.miniapp.platform.connections.CompanionBroker
import dev.miniapp.platform.connections.CompanionConnection
import dev.miniapp.platform.connections.LocationPermission
import dev.miniapp.platform.connections.PlatformAsker
import dev.miniapp.platform.connections.phoneBlocks
import dev.miniapp.platform.data.DiskAppFiles
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.data.LeftToDelete
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.data.RoomStore
import dev.miniapp.platform.data.WidgetPictures
import dev.miniapp.platform.homewidget.HomeWidgets
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.NewApps
import dev.miniapp.platform.install.Remover
import dev.miniapp.platform.notify.AppNotifier
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.web.HiddenPageExecutor
import dev.miniapp.platform.web.MiniAppPage
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltAndroidApp
class PlatformApp : Application(), HasPhoneDoor {
    // From the start, because notices from before a restart have to follow what is undone in the history.
    // All are lazy, because this class also starts the online process, which must never open the saved data.
    @Inject lateinit var notices: Lazy<ChangeNotices>
    @Inject lateinit var remover: Lazy<Remover>
    @Inject lateinit var gateway: Lazy<Gateway>
    @Inject @DoorScope lateinit var scope: Lazy<CoroutineScope>
    @Inject lateinit var homeWidgets: Lazy<HomeWidgets>
    @Inject lateinit var panelDoor: Lazy<PanelDoor>

    override val phoneDoor: PanelDoor
        get() {
            check(!isOnline) { "The assistant works only in the process without internet." }
            return panelDoor.get()
        }

    private val isOnline get() = getProcessName().endsWith(ONLINE_PROCESS)

    override fun onCreate() {
        super.onCreate()
        if (isOnline) return OnlineParts.start(this)
        notices.get()
        // Widgets on the phone's home screen follow what apps save from the start, not only once Home was open.
        homeWidgets.get().watch()
        scope.get().launch {
            remover.get().finish()
            // Android drops alarms when it stops the app for good, and tells nobody. The saved rows bring them back.
            try {
                gateway.get().setNotificationsAgain()
            } catch (e: Exception) {
                // They are set at the next start, or when the phone restarts.
                logQuietly("PlatformApp", e)
            }
        }
    }

    /** Light and dark, and the text size: a widget on the home screen is drawn for each. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isOnline) homeWidgets.get().settle {}
    }

    private companion object {
        /** As the manifest names it. It has the internet, Studio and the outside services. */
        const val ONLINE_PROCESS = ":online"
    }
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
    fun gateway(
        @ApplicationContext context: Context,
        store: RoomStore,
        files: DiskAppFiles,
        executor: HiddenPageExecutor,
        asker: PlatformAsker,
        notifier: AppNotifier,
        @DoorScope scope: CoroutineScope,
        catalog: Catalog,
        location: LocationPermission,
    ): Gateway {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        // The only way out of this process, which has no internet: the online one, asked for one listed service or
        // one approved address at a time.
        val companion = CompanionConnection(context)
        val outside = Outside(
            broker = CompanionBroker(companion::find, done = companion::done),
            phoneBlocks = phoneBlocks(context, location),
            notifier = notifier,
            asker = asker,
            scope = scope,
            catalog = catalog,
        )
        return Gateway(
            store,
            files,
            executor,
            PhoneClock,
            isLocked = { keyguard.isKeyguardLocked },
            outside = outside,
            report = ::logQuietly,
        )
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
        @ApplicationContext context: Context,
        gateway: Gateway,
        searchWords: VectorStore,
        pictures: LastScreens,
        notifier: AppNotifier,
        widgets: WidgetPictures,
    ): Remover {
        fun left(name: String, delete: suspend (String) -> Boolean) =
            LeftToDelete(File(context.noBackupFilesDir, "left-to-delete/$name"), delete)
        return Remover(
            gateway,
            listOf(
                pictures,
                widgets,
                Shortcuts.Icons(context),
                // Alarms, shown notifications and the channel. The gateway takes them too, and this is for a removal
                // that was cut off in between.
                notifier,
                // Not listed from the browser, because that would load it at every start.
                left("profiles") { withContext(Dispatchers.Main) { MiniAppPage.forget(it) } },
                // Nobody can tell which app they belong to, so all of them go. Until the assistant has learned them
                // again, it finds tools by words alone.
                left("search-words") {
                    searchWords.keepOnly(emptySet())
                    true
                },
            ),
        )
    }

    @Provides
    @Singleton
    fun readyApps(@ApplicationContext context: Context, reader: PackageReader) =
        ReadyApps(reader, ReadyApps.Assets(context))

    @Provides
    fun packageReader(catalog: Catalog): PackageReader = PackageReader(
        BuildConfig.TRUSTED_KEYS.split(',').filter { it.isNotEmpty() }.map { Base64.decode(it, Base64.DEFAULT) },
        catalog,
    )
}
