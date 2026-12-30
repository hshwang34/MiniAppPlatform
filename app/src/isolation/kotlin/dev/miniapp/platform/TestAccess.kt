package dev.miniapp.platform

import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.miniapp.core.Gateway
import dev.miniapp.platform.assistant.ChangeNotices
import dev.miniapp.platform.assistant.PhoneAssistant
import dev.miniapp.platform.connections.PlatformAsker
import dev.miniapp.platform.data.LastScreens
import dev.miniapp.platform.data.PlatformDatabase
import dev.miniapp.platform.install.Installer
import dev.miniapp.platform.install.Remover
import dev.miniapp.platform.notify.AppNotifier
import dev.miniapp.platform.playground.ReadyApps
import dev.miniapp.platform.playground.Trials

/** Lets screen tests prepare and check the same gateway that the running app uses. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface TestAccess {
    fun gateway(): Gateway
    fun installer(): Installer
    fun changeNotices(): ChangeNotices
    fun phoneAssistant(): PhoneAssistant
    fun database(): PlatformDatabase
    fun readyApps(): ReadyApps
    fun trials(): Trials
    fun remover(): Remover
    fun pictures(): LastScreens
    fun asker(): PlatformAsker
    fun notifier(): AppNotifier
}
