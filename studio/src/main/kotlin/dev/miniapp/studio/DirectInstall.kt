package dev.miniapp.studio

import dev.miniapp.studio.connection.BuilderEvent
import java.util.concurrent.atomic.AtomicReference

/**
 * Spares the person one tap. Someone who approves an app and stays in the chat until it arrives has said twice that
 * they want it, so the platform's own question opens without a tap on Install. That question is still what decides,
 * and nothing is installed without it.
 *
 * Belongs to one open chat and is kept nowhere. An app that was approved in an earlier visit, or on another phone,
 * waits behind the Install button as before. So does every app after the first try.
 */
internal class DirectInstall {
    private val approved = AtomicReference<BuilderEvent.Preview?>()

    /** The person tapped Approve in this chat. */
    fun approved(preview: BuilderEvent.Preview) = approved.set(preview)

    /**
     * The app to hand to the platform now, or null. It is given once: what arrived after the approval settles it,
     * whether that was the app or anything else.
     *
     * @param inFront false when the person is not looking at this chat. A question must not open over something else.
     */
    fun opens(project: Project, inFront: Boolean): BuilderEvent.Ready? {
        val preview = approved.get() ?: return null
        // The answer to the approval and lines about signing come before it, and settle nothing.
        val next = project.events.firstOrNull {
            it.id > preview.id && it !is BuilderEvent.Progress && it !is BuilderEvent.Answered &&
                it !is BuilderEvent.Unknown
        } ?: return null
        if (!approved.compareAndSet(preview, null)) return null
        val ready = next as? BuilderEvent.Ready ?: return null
        return ready.takeIf {
            inFront && it.version == preview.version && it == project.events.last() && project.allows(it)
        }
    }
}
