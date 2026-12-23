package dev.miniapp.platform.assistant

import android.app.KeyguardManager
import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.miniapp.core.Gateway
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
    fun door(@ApplicationContext context: Context, gateway: Gateway, notices: ChangeNotices) = AssistantDoor(
        gateway,
        isLocked = { context.getSystemService(KeyguardManager::class.java).isKeyguardLocked },
        notice = notices::show,
        undone = notices::showUndone,
    )
}
