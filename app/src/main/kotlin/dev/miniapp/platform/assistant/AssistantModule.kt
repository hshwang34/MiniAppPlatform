package dev.miniapp.platform.assistant

import android.content.Context
import android.content.Intent
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.miniapp.core.Gateway
import dev.miniapp.platform.PhoneClock
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Lives as long as the platform's process, so that a decision is finished whatever else closes. */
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
    fun door(@ApplicationContext context: Context, gateway: Gateway, @DoorScope scope: CoroutineScope) =
        AssistantDoor(gateway, PhoneClock, scope) {
            context.startActivity(
                Intent(context, ApprovalActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
}
