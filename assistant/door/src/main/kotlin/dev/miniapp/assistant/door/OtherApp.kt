package dev.miniapp.assistant.door

import android.content.Context
import android.content.pm.PackageManager

/** What one of the two apps finds when it looks for the other. */
enum class OtherApp {
    TRUSTED,
    MISSING,

    /** An app with this name, but from someone else. Nothing may be sent to it or accepted from it. */
    OTHER_SIGNER;

    companion object {
        fun find(context: Context, packageName: String): OtherApp =
            when (context.packageManager.checkSignatures(packageName, context.packageName)) {
                PackageManager.SIGNATURE_MATCH -> TRUSTED
                PackageManager.SIGNATURE_UNKNOWN_PACKAGE -> MISSING
                else -> OTHER_SIGNER
            }
    }
}
