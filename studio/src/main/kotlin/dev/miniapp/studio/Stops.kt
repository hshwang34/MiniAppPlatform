package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import dev.miniapp.studio.connection.BuilderEvent.StopReason

/**
 * The builder gives the same reason when one attempt was too long or too expensive, after which a message goes on, and
 * when the app has used up everything it may cost, after which nothing does. Until it tells them apart, its sentence does.
 */
private const val USED_UP = "This app has reached its limit"

internal val BuilderEvent.Stopped.isForGood get() = reason == StopReason.LIMIT && text.startsWith(USED_UP)

/** True when nothing more can be made in this project, so nothing may ask for it either. */
internal val Project.isUsedUp: Boolean
    get() = (
        events.lastOrNull {
            it !is BuilderEvent.Progress && it !is BuilderEvent.Unknown
        } as? BuilderEvent.Stopped
        )?.isForGood == true

/** What the person can do after a stop. Null if the builder already said it. The Finish button builds what is drawn. */
internal fun BuilderEvent.Stopped.nextStep(canFinish: Boolean = false): String? = when {
    isForGood -> "This app can't be changed anymore. Start a new app to make something else."
    reason == StopReason.INTERRUPTED -> null
    canFinish -> "Tap Finish, or write what to change."
    else -> "Write a message to go on."
}

/** Whether what is on the phone still works, which matters most to someone whose app stopped being made. */
internal fun BuilderEvent.Stopped.stillWorks(installed: InstalledApp?): String? =
    if (isForGood && installed != null) "${installed.name} on this phone keeps working." else stillWorks
