package dev.miniapp.platform

import android.util.Log

private const val MOST_CAUSES = 4
private const val MOST_FRAMES = 12

/**
 * For an error that nobody is told about, because the work goes on without it. Says what broke and where, but not the
 * error's own words: they can hold what the person saved.
 */
internal fun logQuietly(where: String, error: Throwable) {
    val causes = generateSequence(error) { it.cause }.take(MOST_CAUSES)
    Log.w(
        where,
        causes.joinToString("\ncaused by ") { cause ->
            cause.javaClass.name + cause.stackTrace.take(MOST_FRAMES).joinToString("") { "\n    at $it" }
        },
    )
}
