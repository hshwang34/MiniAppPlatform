package dev.miniapp.platform.assistant

import android.app.KeyguardManager
import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.miniapp.core.Gateway
import dev.miniapp.harness.search.FileVectors
import dev.miniapp.harness.search.VectorStore
import dev.miniapp.phonemodel.PhoneModels
import dev.miniapp.platform.PhoneClock
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Lives as long as the platform's process, so that saving or undoing is finished whatever else closes. */
@Qualifier
annotation class DoorScope

@Module
@InstallIn(SingletonComponent::class)
object AssistantModule {
    @Provides
    @Singleton
    @DoorScope
    fun scope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun door(
        @ApplicationContext context: Context,
        gateway: Gateway,
        phone: PhoneAssistant,
        notices: ChangeNotices,
        @DoorScope scope: CoroutineScope,
    ) = PanelDoor(gateway, phone, scope, isLocked = { isLocked(context) }, undone = notices::showUndone)

    // One instance, because it holds the conversation and the model takes much memory.
    @Provides
    @Singleton
    fun phoneModels(@ApplicationContext context: Context, @DoorScope scope: CoroutineScope) =
        PhoneModels(context, scope)

    // One instance, because it also holds them in memory.
    @Provides
    @Singleton
    fun searchWords(@ApplicationContext context: Context): VectorStore =
        FileVectors(File(context.filesDir, "tool-vectors"))

    @Provides
    @Singleton
    fun phoneAssistant(
        @ApplicationContext context: Context,
        gateway: Gateway,
        notices: ChangeNotices,
        models: PhoneModels,
        searchWords: VectorStore,
        @DoorScope scope: CoroutineScope,
    ) = PhoneAssistant(
        gateway,
        models.assistant,
        scope,
        isLocked = { isLocked(context) },
        notice = notices::show,
        undone = notices::showUndone,
        clock = PhoneClock,
        search = { tools ->
            PhoneSearch(tools, searchWords, gateway, models.search, scope)
        },
    )

    private fun isLocked(context: Context) = context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
}
