package dev.miniapp.studio

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.miniapp.studio.connection.KnownBuilder
import dev.miniapp.studio.connection.PairingToken
import dev.miniapp.studio.connection.replaceWith
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Keeps the token and the certificate's fingerprint together, encrypted with a key that never leaves Android's Keystore. The file is in the folder that
 * Android leaves out of every backup and transfer, and without the key it would be useless elsewhere anyway.
 */
class KeystoreTokens(context: Context, private val name: String = "studio-pairing") : TokenStorage {
    private val file = File(context.noBackupFilesDir, name)
    private val keys by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    private fun key() = keys.getKey(name, null) as SecretKey?

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    override suspend fun read(): KnownBuilder? = onKeystore {
        if (!file.exists()) return@onKeystore null
        try {
            val bytes = file.readBytes()
            val key = key() ?: return@onKeystore null
            if (bytes.size <= IV_BYTES) return@onKeystore null
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            val parts = cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString().split('\n')
            if (parts.size == 2) KnownBuilder(PairingToken(parts[0]), parts[1]) else null
        } catch (_: GeneralSecurityException) {
            // The key was lost or the file changed. The person can pair again.
            null
        }
    }

    override suspend fun write(builder: KnownBuilder) = onKeystore {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        check(cipher.iv.size == IV_BYTES)
        val secret = cipher.doFinal("${builder.token.secret}\n${builder.fingerprint}".encodeToByteArray())
        file.parentFile?.mkdirs()
        file.replaceWith(cipher.iv + secret)
    }

    /** Without the key, a file that can't be deleted holds nothing, and counts as no token. */
    override suspend fun clear() = onKeystore {
        if (keys.containsAlias(name)) keys.deleteEntry(name)
        file.delete()
        Unit
    }

    /** The Keystore reports some failures as a kind of exception that callers don't expect. */
    private suspend fun <T> onKeystore(work: () -> T): T = withContext(Dispatchers.IO) {
        try {
            work()
        } catch (e: ProviderException) {
            throw GeneralSecurityException("The Keystore failed", e)
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
