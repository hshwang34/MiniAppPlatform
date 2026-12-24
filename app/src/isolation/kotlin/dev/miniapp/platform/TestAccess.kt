package dev.miniapp.platform

import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.playground.Trials
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.miniapp.core.Gateway
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.assistant.AssistantDoor
import dev.miniapp.platform.assistant.PhoneAssistant
import dev.miniapp.platform.data.PlatformDatabase

/** Lets screen tests prepare and check the same gateway that the running app uses. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestAccess {
    fun gateway(): Gateway
    fun installer(): Installer
    fun door(): AssistantDoor
    fun phoneAssistant(): PhoneAssistant
    fun database(): PlatformDatabase
    fun readyApps(): ReadyApps
    fun trials(): Trials
}
