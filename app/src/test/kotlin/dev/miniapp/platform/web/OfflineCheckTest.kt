package dev.miniapp.platform.web

import dev.miniapp.core.Refusal
import dev.miniapp.core.RefusalCode
import dev.miniapp.platform.web.OfflineCheck.Errno
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCheckTest {
    private val refused = Errno(isNotPermitted = true)

    private fun check(vararg answers: Errno?) = OfflineCheck(answers.indices.toList()) { answers[it] }

    @Test
    fun itIsOfflineOnlyWhenEveryKindOfSocketIsRefused() {
        assertTrue(check(refused, refused).isOffline)
        assertFalse("the first was made", check(null, refused).isOffline)
        assertFalse("the second was made", check(refused, null).isOffline)
    }

    @Test
    fun anotherErrorProvesNothing() {
        assertFalse(check(Errno(isNotPermitted = false), refused).isOffline)
        assertFalse(check(refused, Errno(isNotPermitted = false)).isOffline)
        assertFalse("nothing was asked", check().isOffline)
    }

    @Test
    fun withoutTheBlockNoAppOpens() {
        check(refused, refused).requireOffline()
        val refusal = assertThrows(Refusal::class.java) { check(null, null).requireOffline() }
        assertEquals(RefusalCode.PHONE_UNSUPPORTED, refusal.code)
    }
}
