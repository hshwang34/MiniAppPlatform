package dev.miniapp.core

import com.google.crypto.tink.subtle.Ed25519Verify
import dev.miniapp.catalog.Catalog
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A package whose signature, hashes and manifest have all been checked. */
class VerifiedPackage internal constructor(
    val manifest: Manifest,
    val manifestText: String,
    /** Identifies this exact content. */
    val revision: String,
    val signerId: String,
    /** Web files by path, without the `web/` prefix. */
    val webFiles: Map<String, ByteArray>,
)

/**
 * Reads a mini-app package: a zip holding `manifest.json`, files under `web/`, `hashes.json` with the
 * SHA-256 of every other file, and `hashes.sig` with an Ed25519 signature over `hashes.json`.
 *
 * Everything is held in memory until it is verified, so an unverified file never reaches storage.
 */
class PackageReader(
    private val trustedPublicKeys: List<ByteArray>,
    /** The blocks this platform knows. */
    private val catalog: Catalog = Catalog.standard,
) {

    fun read(input: InputStream): VerifiedPackage {
        val bytes = readLimited(input, MAX_PACKAGE_BYTES)
        val files = unzip(bytes)

        val hashes = files[HASHES] ?: missing(HASHES)
        val signature = files[SIGNATURE] ?: missing(SIGNATURE)
        val signer = trustedPublicKeys.find { verifies(it, signature, hashes) } ?: refuse(
            RefusalCode.PACKAGE_BAD_SIGNATURE,
            "This package is not signed by a developer this phone trusts, or it was altered.",
        )

        val content = files - HASHES - SIGNATURE
        checkHashes(readHashList(hashes), content)

        val manifestText = (content[MANIFEST] ?: missing(MANIFEST)).decodeToString()
        checkPage(content[INDEX] ?: missing(INDEX))
        // An app has a widget exactly when it has this page, which is opened as a page too.
        content[WIDGET]?.let(::checkPage)
        return VerifiedPackage(
            manifest = Manifest.parse(manifestText, catalog),
            manifestText = manifestText,
            revision = sha256(hashes),
            signerId = sha256(signer),
            webFiles = (content - MANIFEST).mapKeys { it.key.removePrefix(WEB) },
        )
    }

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val files = LinkedHashMap<String, ByteArray>()
        val seen = HashSet<String>()
        var remaining = MAX_CONTENT_BYTES
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name
                    if (!isAllowedPath(path)) refuse(
                        RefusalCode.PACKAGE_UNSAFE_PATH,
                        "This package contains a file in a place that is not allowed.",
                    )
                    // Compared without case so that two entries can never land on one file.
                    if (!seen.add(path.lowercase())) refuse(
                        RefusalCode.PACKAGE_DUPLICATE_FILE,
                        "This package contains the same file twice.",
                    )
                    if (seen.size > MAX_FILES) tooLarge()
                    val content = readLimited(zip, minOf(MAX_FILE_BYTES, remaining))
                    remaining -= content.size
                    files[path] = content
                }
            }
        } catch (e: IOException) {
            throw damaged(e)
        } catch (e: IllegalArgumentException) {
            throw damaged(e) // Undecodable entry names.
        }
        if (files.isEmpty()) throw damaged(null)
        return files
    }

    private fun readHashList(bytes: ByteArray): Map<String, String> {
        val list = SafeJson.parseObject(bytes.decodeToString(), MAX_FILE_BYTES)?.get("files") as? JsonObject
        val hashes = list?.mapValues { (it.value as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }
        if (hashes == null || hashes.values.any { it == null }) throw damaged(null)
        return hashes.mapValues { it.value!! }
    }

    private fun checkHashes(expected: Map<String, String>, content: Map<String, ByteArray>) {
        (content.keys - expected.keys).firstOrNull()?.let {
            refuse(RefusalCode.PACKAGE_UNLISTED_FILE, "This package contains an unexpected file: $it.")
        }
        (expected.keys - content.keys).firstOrNull()?.let { missing(it) }
        for ((path, bytes) in content) {
            if (sha256(bytes) != expected[path]) refuse(
                RefusalCode.PACKAGE_CHANGED_FILE,
                "A file in this package was changed after it was signed: $path.",
            )
        }
    }

    /**
     * The page guard that removes WebRTC stops scripts from making frames, but it can't stop frames
     * written in the page itself. Only this file and the widget's can become a page, so checking those is enough.
     */
    private fun checkPage(bytes: ByteArray) {
        val text = String(bytes, Charsets.ISO_8859_1)
        // A UTF-16 mark would make the browser read different text from the text checked here.
        val otherEncoding = text.startsWith("\u00FE\u00FF") || text.startsWith("\u00FF\u00FE")
        if (otherEncoding || embeddedPage.containsMatchIn(text)) refuse(
            RefusalCode.PACKAGE_UNSAFE_PAGE,
            "This package's page contains another page, which is not allowed.",
        )
    }

    private fun verifies(key: ByteArray, signature: ByteArray, hashes: ByteArray) = try {
        Ed25519Verify(key).verify(signature, SIGNING_CONTEXT.encodeToByteArray() + hashes)
        true
    } catch (_: GeneralSecurityException) {
        false
    }

    companion object {
        const val MANIFEST = "manifest.json"
        const val HASHES = "hashes.json"
        const val SIGNATURE = "hashes.sig"
        const val WEB = "web/"
        const val INDEX = "web/index.html"
        const val WIDGET = "web/widget.html"

        /** Prefixed to the signed bytes so a signature made for another purpose is never accepted. */
        const val SIGNING_CONTEXT = "miniapp-package-v1\n"

        internal const val MAX_PACKAGE_BYTES = 10 * 1024 * 1024
        internal const val MAX_FILE_BYTES = 5 * 1024 * 1024
        internal const val MAX_CONTENT_BYTES = 20 * 1024 * 1024
        internal const val MAX_FILES = 500

        private const val MAX_PATH = 200
        private val webPath = Regex("web(/[A-Za-z0-9_][A-Za-z0-9._-]*)+")

        private val embeddedPage =
            Regex("<(iframe|frame|frameset|fencedframe|portal|object|embed)\\b", RegexOption.IGNORE_CASE)

        private fun isAllowedPath(path: String) = path == MANIFEST || path == HASHES || path == SIGNATURE ||
            (path.length <= MAX_PATH && webPath.matches(path))

        private fun readLimited(input: InputStream, limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) return out.toByteArray()
                if (out.size() + count > limit) tooLarge()
                out.write(buffer, 0, count)
            }
        }

        private fun tooLarge(): Nothing =
            refuse(RefusalCode.PACKAGE_TOO_LARGE, "This package is too large to install.")

        private fun missing(path: String): Nothing =
            refuse(RefusalCode.PACKAGE_MISSING_FILE, "This package is incomplete. It has no $path.")

        private fun damaged(cause: Throwable?) =
            Refusal(RefusalCode.PACKAGE_DAMAGED, "This file is damaged or is not a mini-app package.", cause)
    }
}

/** In hex. */
internal fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
