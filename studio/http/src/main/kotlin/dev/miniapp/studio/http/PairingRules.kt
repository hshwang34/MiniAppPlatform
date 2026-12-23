package dev.miniapp.studio.http

import dev.miniapp.studio.connection.PairingToken
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

// The rules are in builder/contract/studio-api/README.md, with test vectors in pairing.json.

private const val LETTERS = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val LENGTH = 27
private val separators = Regex("[ \\t\\r\\n\\u00a0\\u002d\\u2010-\\u2015\\u2212]")
private val base64Url = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

/** Null when it can't be a code. */
internal fun readCode(typed: String): PairingToken? {
    val letters = typed.replace(separators, "").map { typedLetter ->
        // Only a to z, because in some languages other letters change too.
        when (val letter = if (typedLetter in 'a'..'z') typedLetter - 32 else typedLetter) {
            'O' -> '0'
            'I', 'L' -> '1'
            else -> letter
        }
    }
    if (letters.size != LENGTH || letters.any { it !in LETTERS }) return null
    val remainder = letters.fold(0) { sum, letter ->
        val twice = sum * 2
        (if (twice >= 32) twice xor 37 else twice) xor LETTERS.indexOf(letter)
    }
    return if (remainder == 0) PairingToken(letters.joinToString("")) else null
}

internal fun encode(bytes: ByteArray) = base64Url.encode(bytes)

internal fun fingerprint(certificate: X509Certificate) =
    encode(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))

/** True when whoever wrote [proof] knows the token and meant exactly this certificate. */
internal fun proves(proof: String, token: PairingToken, nonce: String, fingerprint: String): Boolean {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(token.secret.toByteArray(Charsets.US_ASCII), "HmacSHA256"))
    val expected = encode(mac.doFinal("miniapp-builder:hello:v1:$nonce:$fingerprint".toByteArray(Charsets.US_ASCII)))
    return sameText(expected, proof)
}

/** Takes equally long wherever the difference is. */
internal fun sameText(a: String, b: String) = MessageDigest.isEqual(a.encodeToByteArray(), b.encodeToByteArray())
