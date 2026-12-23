package dev.miniapp.studio

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the device's real Keystore. */
@RunWith(AndroidJUnit4::class)
class KeystoreTokensTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "studio-pairing-test"
    private val file = File(context.noBackupFilesDir, name)
    private val kept = KnownBuilder(PairingToken("a secret for this test"), "fingerprint")

    // Each one starts fresh, as after the app was closed.
    private fun tokens() = KeystoreTokens(context, name)

    @After
    fun clear() = runBlocking { tokens().clear() }

    @Test
    fun aTokenIsKeptOnlyEncryptedAndOutsideBackups() = runBlocking {
        assertNull(tokens().read())
        tokens().write(kept)
        assertEquals(kept, tokens().read())
        assertFalse(file.readBytes().decodeToString().contains("a secret"))

        val other = KnownBuilder(PairingToken("another"), "other")
        tokens().write(other)
        assertEquals(other, tokens().read())
    }

    @Test
    fun afterUnpairingAnOldCopyOfTheFileIsUseless() = runBlocking {
        tokens().write(kept)
        val copy = file.readBytes()
        tokens().clear()
        assertFalse(file.exists())
        file.writeBytes(copy)
        assertNull(tokens().read())
        // Pairing again works, also with a leftover file.
        tokens().write(kept)
        assertEquals(kept, tokens().read())
    }

    @Test
    fun aChangedFileCountsAsNotPaired() = runBlocking {
        tokens().write(kept)
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        assertNull(tokens().read())
        file.writeBytes(ByteArray(3))
        assertNull(tokens().read())
    }
}
