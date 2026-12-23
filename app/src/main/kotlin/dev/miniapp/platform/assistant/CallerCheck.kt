package dev.miniapp.platform.assistant

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import dev.miniapp.assistant.door.Door
import dev.miniapp.assistant.door.OtherApp

/**
 * Knows the platform's companion app by its signature and its package name. Android already asks for a
 * permission before anyone gets in, but another app could have defined that permission first.
 */
class CallerCheck(private val context: Context) {
    private val packages: PackageManager = context.packageManager

    fun isCompanion(uid: Int): Boolean = uid != Process.myUid() &&
        packages.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH &&
        packages.getPackagesForUid(uid)?.toList() == listOf(Door.COMPANION_PACKAGE)

    /** @param packageName from Android, which gives null when nobody waits for an answer. */
    fun isCompanion(packageName: String?): Boolean = packageName == Door.COMPANION_PACKAGE &&
        OtherApp.find(context, packageName) == OtherApp.TRUSTED
}
