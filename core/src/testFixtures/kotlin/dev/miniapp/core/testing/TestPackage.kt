package dev.miniapp.core.testing

import com.google.crypto.tink.subtle.Ed25519Sign
import dev.miniapp.core.PackageReader
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Signs packages with a key made for one test run. */
class TestSigner {
    private val keys = Ed25519Sign.KeyPair.newKeyPair()
    val publicKey: ByteArray = keys.publicKey

    fun sign(hashes: ByteArray): ByteArray =
        Ed25519Sign(keys.privateKey).sign(PackageReader.SIGNING_CONTEXT.encodeToByteArray() + hashes)
}

/** Builds good packages, and bad ones by changing one part. */
class TestPackage(manifest: String, web: Map<String, ByteArray> = mapOf("index.html" to INDEX)) {
    val content: MutableMap<String, ByteArray> = LinkedHashMap<String, ByteArray>().apply {
        put(PackageReader.MANIFEST, manifest.encodeToByteArray())
        web.forEach { (path, bytes) -> put(PackageReader.WEB + path, bytes) }
    }

    fun hashes(): ByteArray = content.entries
        .joinToString(",", """{"files":{""", "}}") { """"${it.key}":"${sha256(it.value)}"""" }
        .encodeToByteArray()

    fun build(signer: TestSigner): ByteArray {
        val hashes = hashes()
        return zip(
            content.toList() + listOf(
                PackageReader.HASHES to hashes,
                PackageReader.SIGNATURE to signer.sign(hashes),
            ),
        )
    }

    companion object {
        private val INDEX = "<!doctype html><title>Test</title>".encodeToByteArray()

        /** Names must differ, because [ZipOutputStream] refuses duplicates. */
        fun zip(files: List<Pair<String, ByteArray>>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                for ((path, bytes) in files) {
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return out.toByteArray()
        }

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
