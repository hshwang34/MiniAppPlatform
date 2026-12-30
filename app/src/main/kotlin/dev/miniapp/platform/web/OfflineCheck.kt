package dev.miniapp.platform.web

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import java.io.FileDescriptor

/**
 * Finds out whether Android really keeps this process offline, as the manifest asks with `<deny-permission>`. Android's
 * manifest reference doesn't mention that feature, so a phone could ignore it and nobody would notice.
 *
 * It asks Android for a socket and sends nothing. An offline process gets `EPERM` instead of one. Any other answer
 * proves nothing and counts as online.
 */
class OfflineCheck(
    private val families: List<Int> = listOf(OsConstants.AF_INET, OsConstants.AF_INET6),
    private val open: (family: Int) -> Errno? = ::openAndClose,
) {
    /** What Android answered in place of a socket. */
    data class Errno(val isNotPermitted: Boolean)

    val isOffline: Boolean by lazy { families.isNotEmpty() && families.all { open(it)?.isNotPermitted == true } }

    fun requireOffline() {
        if (!isOffline) throw Refusal(
            RefusalCode.PHONE_UNSUPPORTED,
            "MiniApps can't keep apps offline on this phone, so it won't open them.",
        )
    }

    companion object {
        /** One for the process, because the answer doesn't change while it runs. */
        val ofThisProcess = OfflineCheck()

        /** Null when a socket was made. */
        private fun openAndClose(family: Int): Errno? {
            val socket: FileDescriptor = try {
                Os.socket(family, OsConstants.SOCK_STREAM, 0)
            } catch (e: ErrnoException) {
                return Errno(e.errno == OsConstants.EPERM)
            }
            Os.close(socket)
            return null
        }
    }
}
