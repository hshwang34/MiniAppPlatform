package dev.miniapp.platform.assistant

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import dev.miniapp.assistant.door.Door

/**
 * Knows the platform's companion app by its signature and its package name. Android already asks for a
 * permission before anyone can bind, but another app could have defined that permission first.
 */
class CallerCheck(context: Context) {
    private val packages: PackageManager = context.packageManager

    fun isAssistant(uid: Int): Boolean = uid != Process.myUid() &&
        packages.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH &&
        packages.getPackagesForUid(uid)?.toList() == listOf(Door.COMPANION_PACKAGE)
}
