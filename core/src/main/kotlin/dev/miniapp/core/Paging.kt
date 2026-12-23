package dev.miniapp.core

import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonPrimitive

/** Where a record stands when an app's records are listed newest first. It never changes for a record. */
data class RecordPosition(val createdAt: Long, val id: String) {
    companion object {
        /** Before the newest record. */
        val START = RecordPosition(Long.MAX_VALUE, "")
    }
}

/**
 * One part of a longer list.
 *
 * @property nextCursor asks for the next part, or null at the end.
 * @property changed true when any of the app's data changed since the first part was read. The parts
 * together may then not match any single moment.
 */
class RecordPage(val records: List<Record>, val nextCursor: String?, val changed: Boolean)

/**
 * Marks the last record of a page by its values and not by a count, so records added or deleted in the
 * meantime don't move the place where the next page starts.
 *
 * It is not a secret and not proof of anything: whoever sends one can only reach what the same request
 * could reach without it.
 *
 * @property query stops a cursor from being used with another question.
 * @property stamp the state of the app's data when the first page was read.
 */
@Serializable
internal data class Cursor(
    val query: String,
    val key: JsonPrimitive? = null,
    val createdAt: Long,
    val id: String,
    val stamp: String,
) {
    val position get() = RecordPosition(createdAt, id)

    fun encode(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(json.encodeToString(this).encodeToByteArray())

    companion object {
        const val MAX_CHARS = 4096

        fun decode(text: String, query: String): Cursor {
            val cursor = if (text.length > MAX_CHARS) null else try {
                json.decodeFromString<Cursor>(Base64.getUrlDecoder().decode(text).decodeToString())
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            if (cursor == null) refuse(RefusalCode.INVALID_INPUT, "This cursor is not valid. Start from the beginning.")
            if (cursor.query != query) refuse(
                RefusalCode.INVALID_INPUT,
                "This cursor belongs to a different request. Start from the beginning.",
            )
            return cursor
        }
    }
}

internal fun fingerprint(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).take(12)
        .joinToString("") { "%02x".format(it) }

/** Changes whenever the app's saved data does. Hashed, because it is built from the gateway's own ids. */
internal suspend fun ReadTransaction.stamp(appId: String) = fingerprint(recordStamp(appId))
