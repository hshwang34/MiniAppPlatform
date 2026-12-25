package dev.miniapp.companion.connections

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Android's permission on the service is not enough: an app that defined the permission before the platform was
 * installed holds it. So this check is what keeps strangers out.
 */
class CallersTest {
    private val platform = "dev.miniapp.platform"

    /** A phone with this app as user 10, and one other app or group of apps as user 20. */
    private fun callers(signedAlike: Boolean, vararg names: String) = Callers(
        object : InstalledApps {
            override val ownUid = 10

            override fun signedLikeThisApp(uid: Int) = uid == ownUid || uid == 20 && signedAlike

            override fun packagesOf(uid: Int) = when (uid) {
                20 -> names.toList()
                ownUid -> listOf("this.app")
                else -> emptyList()
            }
        },
        platform,
    )

    @Test
    fun `the platform is let in`() {
        assertTrue(callers(signedAlike = true, platform).isPlatform(20))
    }

    @Test
    fun `a stranger is refused`() {
        assertFalse(callers(signedAlike = false, "some.other.app").isPlatform(20))
    }

    @Test
    fun `an app with the platform's name from another signer is refused`() {
        assertFalse(callers(signedAlike = false, platform).isPlatform(20))
    }

    @Test
    fun `an app from the same signer with another name is refused`() {
        assertFalse(callers(signedAlike = true, "dev.miniapp.platform.other").isPlatform(20))
    }

    @Test
    fun `the platform is refused when it shares its user id with another app`() {
        assertFalse(callers(signedAlike = true, platform, "some.other.app").isPlatform(20))
        assertFalse(callers(signedAlike = true, "some.other.app", platform).isPlatform(20))
    }

    @Test
    fun `this app itself and a user id that nobody has are refused`() {
        val callers = callers(signedAlike = true, platform)
        assertFalse(callers.isPlatform(10))
        assertFalse(callers.isPlatform(30))
    }
}
