package dev.miniapp.harness.search

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Whether a text is something that is searched, or something that a person says. */
enum class Kind { DOCUMENT, QUERY }

/** The model that turns a text into numbers. Texts with a similar meaning get vectors in a similar direction. */
interface Embedder {
    /** Names the exact model file, because vectors of two models can't be compared. */
    val name: String

    /**
     * One vector for each text, all of the same length. The two kinds may differ: LFM2.5 was trained with "query: " and
     * "document: " in front of the text, and adding that is the embedder's job.
     */
    suspend fun embed(texts: List<String>, kind: Kind): List<FloatArray>
}

/** Keeps vectors, so that only new texts are computed. A key says nothing about its text. */
interface VectorStore {
    /** Those of [keys] that are here. */
    suspend fun get(keys: Set<String>): Map<String, FloatArray>
    suspend fun put(vectors: Map<String, FloatArray>)
    /** Forgets everything else, such as the texts of a removed app. */
    suspend fun keepOnly(keys: Set<String>)

    companion object {
        /** 64 hexadecimal digits. */
        fun key(model: String, text: String, kind: Kind): String =
            MessageDigest.getInstance("SHA-256").digest("$model\n$kind\n$text".encodeToByteArray()).joinToString("") {
                "%02x".format(it)
            }
    }
}

class InMemoryVectors : VectorStore {
    private val known = LinkedHashMap<String, FloatArray>()
    private val lock = Mutex()

    override suspend fun get(keys: Set<String>) = lock.withLock { known.filterKeys { it in keys } }
    override suspend fun put(vectors: Map<String, FloatArray>) = lock.withLock { known.putAll(vectors) }
    override suspend fun keepOnly(keys: Set<String>) { lock.withLock { known.keys.retainAll(keys) } }
}

/**
 * Vectors in one file and in memory: a mark, their length, then each key and its numbers. New ones are written at the
 * end. The file can be made again at any time, so one that can't be read is simply started again.
 */
class FileVectors(private val file: File) : VectorStore {
    private var known: LinkedHashMap<String, FloatArray>? = null
    private val lock = Mutex()

    override suspend fun get(keys: Set<String>) = locked { all -> all.filterKeys { it in keys } }

    override suspend fun put(vectors: Map<String, FloatArray>) = locked { all ->
        val size = vectors.values.firstOrNull()?.size ?: return@locked
        require(vectors.values.all { it.size == size }) { "Vectors of different lengths" }
        val new = vectors.filterKeys { it !in all }
        // Another model. Its vectors can't be in one file with the old ones.
        val other = all.values.firstOrNull()?.let { it.size != size } == true
        if (other) all.clear()
        all += new
        if (other || !file.exists()) write(all) else file.appendBytes(bytes(new, size))
    }

    override suspend fun keepOnly(keys: Set<String>) = locked { all -> if (all.keys.retainAll(keys)) write(all) }

    private suspend fun <T> locked(use: (LinkedHashMap<String, FloatArray>) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock { use(known ?: read().also { known = it }) }
    }

    private fun read(): LinkedHashMap<String, FloatArray> {
        val all = LinkedHashMap<String, FloatArray>()
        if (!file.exists()) return all
        val whole = try {
            file.inputStream().buffered().use { input ->
                val head = ByteArray(HEAD)
                val size = if (input.readFully(head)) ByteBuffer.wrap(head).run { if (int == MARK) int else 0 } else 0
                if (size !in 1..MAX_SIZE) return@use false
                val entry = ByteArray(KEY + size * Float.SIZE_BYTES)
                while (input.readFully(entry)) {
                    val key = entry.copyOf(KEY).joinToString("") { "%02x".format(it) }
                    all[key] = FloatArray(size).also {
                        ByteBuffer.wrap(entry, KEY, entry.size - KEY).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(
                            it,
                        )
                    }
                }
                file.length() == HEAD + all.size.toLong() * entry.size
            }
        } catch (_: IOException) {
            false
        }
        // The app was stopped while writing. What comes after a half entry would be read at the wrong place.
        if (!whole) write(all)
        return all
    }

    private fun write(all: Map<String, FloatArray>) {
        val size = all.values.firstOrNull()?.size
        if (size == null) {
            file.delete()
            return
        }
        val new = File(file.path + ".new")
        new.outputStream().buffered().use { out ->
            out.write(ByteBuffer.allocate(HEAD).putInt(MARK).putInt(size).array())
            for (entry in all.entries) out.write(bytes(mapOf(entry.toPair()), size))
        }
        Files.move(new.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun bytes(vectors: Map<String, FloatArray>, size: Int): ByteArray {
        val out = ByteBuffer.allocate(vectors.size * (KEY + size * Float.SIZE_BYTES)).order(ByteOrder.LITTLE_ENDIAN)
        for ((key, vector) in vectors) {
            require(key.length == 2 * KEY) { "Not a key" }
            out.put(ByteArray(KEY) { key.substring(2 * it, 2 * it + 2).toInt(16).toByte() })
            vector.forEach(out::putFloat)
        }
        return out.array()
    }

    /** False when fewer bytes are left. `InputStream.readNBytes` is missing on older Android versions. */
    private fun java.io.InputStream.readFully(into: ByteArray): Boolean {
        var at = 0
        while (at < into.size) {
            val count = read(into, at, into.size - at)
            if (count < 0) return false
            at += count
        }
        return true
    }

    private companion object {
        const val MARK = 0x56454331
        const val HEAD = 8
        const val KEY = 32
        const val MAX_SIZE = 8192
    }
}
