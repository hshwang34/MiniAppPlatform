package android.database

/**
 * Android's own class, in place of the empty one that unit tests get. That one forgets its message, and Room reads
 * the message to tell a row that is already there from a real error.
 */
open class SQLException @JvmOverloads constructor(message: String? = null, cause: Throwable? = null) :
    RuntimeException(message, cause)
