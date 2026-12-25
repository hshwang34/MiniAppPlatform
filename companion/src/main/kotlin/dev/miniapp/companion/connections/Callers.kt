package dev.miniapp.companion.connections

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import dev.miniapp.assistant.door.Door

/** What Android knows about the apps on this phone, as far as the check needs it. */
internal interface InstalledApps {
    val ownUid: Int

    fun signedLikeThisApp(uid: Int): Boolean

    /** The names of all apps that run as [uid]. */
    fun packagesOf(uid: Int): List<String>
}

/**
 * Knows the platform by its signature and its package name. Android already asks for a permission before anyone gets
 * in, but another app could have defined that permission first.
 */
internal class Callers(private val apps: InstalledApps, private val platform: String = Door.PLATFORM_PACKAGE) {
    fun isPlatform(uid: Int): Boolean = uid != apps.ownUid &&
        apps.signedLikeThisApp(uid) &&
        // An app that shares its user id with others is not the platform, whoever signed it.
        apps.packagesOf(uid) == listOf(platform)
}

internal class AndroidApps(context: Context) : InstalledApps {
    private val packages: PackageManager = context.packageManager

    override val ownUid: Int get() = Process.myUid()

    override fun signedLikeThisApp(uid: Int): Boolean =
        packages.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH

    override fun packagesOf(uid: Int): List<String> = packages.getPackagesForUid(uid)?.toList().orEmpty()
}
