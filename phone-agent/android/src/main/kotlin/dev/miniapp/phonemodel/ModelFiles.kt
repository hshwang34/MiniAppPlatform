package dev.miniapp.phonemodel

import java.io.File
import java.security.MessageDigest

/** A model file, down to the last byte. Another version of a model is another file. */
class ModelFile(val name: String, val bytes: Long, val sha256: String) {
    companion object {
        /** Answers. The same file as in the measurements in phone-agent/eval. */
        val ASSISTANT = ModelFile(
            "LFM3-1.7B_mixed_int4_ekv4096.litertlm",
            1_441_693_696,
            "662dd1c3d844081ccfaaac8ee26daf477788f08aedbc7588d52465296064de64",
        )

        /** Turns sentences into numbers, for finding tools by meaning. */
        val SEARCH = ModelFile(
            "LFM2.5-Embedding-350M_wi8fc.litertlm",
            370_278_400,
            "e941f90e1750d7ad8f7517a14f86494c1110006d72ecc8c369577b6fcab5cdb3",
        )
    }
}

enum class ModelState { READY, LOADING, MISSING, DAMAGED }

/** Thrown when there is no model to ask. */
class NoModel(val state: ModelState) : Exception("The model is $state.")

/**
 * The model files in one folder of the app. Reading a whole file takes seconds, so that is done once, and the result
 * is kept next to the file until the file changes.
 */
class ModelFiles(private val folder: File) {
    fun path(file: ModelFile) = File(folder, file.name)

    /** Quick, so a wrong file of the right size is only found by [check]. */
    fun state(file: ModelFile): ModelState {
        val path = path(file)
        return when {
            !path.isFile -> ModelState.MISSING
            path.length() != file.bytes || remembered(file) == false -> ModelState.DAMAGED
            else -> ModelState.READY
        }
    }

    /**
     * Reads the whole file the first time. A damaged one could crash the native code that reads it.
     *
     * @throws NoModel
     */
    fun check(file: ModelFile): File {
        state(file).let { if (it != ModelState.READY) throw NoModel(it) }
        val path = path(file)
        if (remembered(file) == null) {
            val mark = mark(file)
            val right = sha256(path) == file.sha256
            note(file).writeText("$mark $right")
            if (!right) throw NoModel(ModelState.DAMAGED)
        }
        return path
    }

    private fun note(file: ModelFile) = File(folder, "${file.name}.checked")

    private fun mark(file: ModelFile) = "${file.sha256} ${path(file).lastModified()}"

    /** Null if this file was not checked yet. */
    private fun remembered(file: ModelFile): Boolean? {
        val note = note(file).takeIf { it.isFile }?.readText() ?: return null
        return if (note.substringBeforeLast(' ') == mark(file)) note.substringAfterLast(' ').toBooleanStrictOrNull()
        else null
    }

    private fun sha256(path: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        path.inputStream().use { input ->
            val part = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(part)
                if (read < 0) break
                digest.update(part, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
