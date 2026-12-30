package dev.miniapp.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class Repeat { NONE, DAILY, WEEKLY }

/**
 * A notification that an app scheduled: fixed words at a time. The saved row is the truth. An alarm is only a copy
 * of it, which Android may lose or deliver late.
 *
 * @property text one line that the app wrote. The title is the app's name, written by the platform.
 * @property at as the app gave it: a local time without a zone, such as `2026-07-16T20:00`.
 * @property nextAt when it is due next, in the same form.
 */
data class AppNotification(
    val appId: String,
    val id: String,
    val text: String,
    val at: String,
    val repeat: Repeat,
    val nextAt: String,
) {
    /** When it is due next, in the time zone the phone has now. */
    fun nextAtMillis(zone: ZoneId): Long = LocalDateTime.parse(nextAt).atZone(zone).toInstant().toEpochMilli()
}

/** Android's side of notifications: alarms and what is shown. It decides nothing. */
interface Notifier {
    /**
     * False when Android's own permission or switch for notifications is off. This is the first moment an app really
     * schedules something, so Android's question may be asked here.
     */
    suspend fun allowed(): Boolean

    /** Sets the alarm for [AppNotification.nextAt], in place of an earlier one with the same app and id. */
    suspend fun schedule(notification: AppNotification)

    /** Takes back the alarm, and what is shown for it. */
    suspend fun cancel(appId: String, id: String)

    /** Shows it now. Only the gateway calls this, after [Gateway.notificationDue] found that it may be shown. */
    suspend fun show(appName: String, notification: AppNotification)

    /** For an app that was removed: its alarms, what is shown and its channel. */
    suspend fun forget(appId: String)
}

/** The rules for notifications. Nobody is asked about them, so the limits here carry the weight. */
internal class Notifications(
    private val store: Store,
    private val clock: Clock,
    private val newId: () -> String,
    private val outside: Outside?,
    private val report: Report,
) {
    /**
     * Whatever is handed to Android for an app, and the removal of an app, take turns. Otherwise an alarm that fires
     * while its app is removed could read its row, wait, and then show a notification or set an alarm for an app
     * that is gone, after everything of it was taken away.
     */
    private val posting = Mutex()

    /**
     * Hands something to Android for an app that is still there. Looked up under the lock: a removal either was
     * done before, and then nothing is handed over, or it waits for this and takes it away again.
     */
    private suspend fun post(appId: String, act: suspend (Notifier) -> Unit) {
        val notifier = outside?.notifier ?: return
        posting.withLock { if (store.read { it.app(appId) } != null) act(notifier) }
    }

    private class Due(val appName: String, val show: AppNotification?, val again: AppNotification?)

    suspend fun set(app: InstalledApp, live: suspend (ReadTransaction) -> Unit, params: JsonObject): JsonObject {
        val outside = outside ?: unsupported()
        val id = id(params)
        val text = params.text("text")
        // A line break is an invisible character too. And something must be there to read: a text of nothing but
        // spaces of any kind, also those that don't break a line, would be a notification that says nothing.
        val says = text != null && text.codePoints().anyMatch {
            !Character.isWhitespace(it) && !Character.isSpaceChar(it)
        }
        if (text == null || !says || visibleText(text) != text || text.codePointCount(0, text.length) > MAX_TEXT) {
            refuse(RefusalCode.INVALID_INPUT, "\"text\" must be one line of 1 to $MAX_TEXT visible characters.")
        }
        val repeat = Repeat.entries.find { it.name.lowercase() == params.text("repeat") }
            ?: refuse(RefusalCode.INVALID_INPUT, "\"repeat\" must be none, daily or weekly.")
        if ("when" in params) {
            refuse(RefusalCode.INVALID_INPUT, "A notification can't depend on data yet. Leave \"when\" out.")
        }
        val given = params.text("at")?.takeIf { AT.matches(it) } ?: wrongTime()
        val at = localTime(given) ?: wrongTime()
        val next = first(at, repeat, now(outside), outside.zone())
            ?: refuse(RefusalCode.INVALID_INPUT, "\"at\" must be in the future and within $MAX_DAYS days.")
        val notification = AppNotification(app.appId, id, text, given, repeat, next.toString())

        store.read { tx -> requireOn(tx, app, live) }
        if (!outside.notifier.allowed()) refuse(
            RefusalCode.PHONE_SETTING_OFF,
            "Notifications are turned off for MiniApps in the phone's settings.",
        )
        store.transaction { tx ->
            requireOn(tx, app, live)
            val all = tx.notifications(app.appId)
            if (all.size >= MAX_SCHEDULED && all.none { it.id == id }) refuse(
                RefusalCode.LIMIT_REACHED,
                "${app.name} has $MAX_SCHEDULED notifications scheduled already. Cancel one first.",
            )
            tx.putNotification(notification)
        }
        post(app.appId) { it.schedule(notification) }
        return notification.toJson()
    }

    private suspend fun requireOn(tx: ReadTransaction, app: InstalledApp, live: suspend (ReadTransaction) -> Unit) {
        live(tx)
        val facts = tx.facts(app.appId)
        if (!facts.opened) refuse(RefusalCode.NEEDS_SCREEN, "${app.name} was never opened.")
        if (!facts.notificationsOn) refuse(
            RefusalCode.ACCESS_OFF,
            "Notifications of ${app.name} are turned off. You can turn them on in Access.",
        )
    }

    suspend fun list(app: InstalledApp, live: suspend (ReadTransaction) -> Unit): JsonObject = store.read { tx ->
        live(tx)
        val all = tx.notifications(app.appId)
        buildJsonObject { putJsonArray("notifications") { for (notification in all) add(notification.toJson()) } }
    }

    suspend fun cancel(app: InstalledApp, live: suspend (ReadTransaction) -> Unit, params: JsonObject): JsonObject {
        val id = id(params)
        store.transaction { tx ->
            live(tx)
            tx.deleteNotification(app.appId, id)
        }
        outside?.notifier?.cancel(app.appId, id)
        return buildJsonObject { put("id", id) }
    }

    /**
     * An alarm has fired. Decides here, from the saved rows, whether anything is shown: the app is still installed,
     * the notification still exists and is due, the app's switch is on and it has not shown [MAX_SHOWN] today. An
     * alarm without a row shows nothing.
     */
    suspend fun due(appId: String, id: String) {
        val outside = outside ?: return
        val now = now(outside)
        val zone = outside.zone()
        val due = store.transaction { tx ->
            val app = tx.app(appId) ?: return@transaction null
            val notification = tx.notifications(appId).find { it.id == id } ?: return@transaction null
            // An app that this version can't read any more can't be opened either. It says nothing, and stops trying.
            if (app.manifestOrNull(outside.catalog) == null) {
                tx.deleteNotification(appId, id)
                return@transaction null
            }
            val facts = tx.facts(appId)
            if (!facts.notificationsOn) return@transaction null
            val time = localTime(notification.nextAt) ?: now
            // Android may deliver an alarm early, or once more. The row decides, so the alarm is only set again.
            // Compared as moments and not as times on the clock: when the clock is set back an hour, the same time
            // comes twice, and the alarm that was set is the first of the two.
            if (notification.nextAtMillis(zone) > clock.wallMillis()) return@transaction Due(
                app.name,
                null,
                notification,
            )
            val again = if (notification.repeat == Repeat.NONE) null
            else notification.copy(nextAt = after(time, notification.repeat, zone).toString())
            if (again == null) tx.deleteNotification(appId, id) else tx.putNotification(again)
            val today = now.toLocalDate().toString()
            val count = if (facts.shownDay == today) facts.shownCount else 0
            if (count >= MAX_SHOWN) {
                tx.putLogLine(LoggedRequest(newId(), appId, clock.wallMillis(), WHAT, null, Outcome.DROPPED))
                Due(app.name, null, again)
            } else {
                tx.putFacts(appId, facts.copy(shownDay = today, shownCount = count + 1))
                Due(app.name, notification, again)
            }
        } ?: return
        post(appId) { notifier ->
            due.again?.let { notifier.schedule(it) }
            due.show?.let { notifier.show(due.appName, it) }
        }
    }

    /** The person's switch for one app. Off takes the alarms back and keeps the rows. On sets them again. */
    suspend fun switch(appId: String, on: Boolean) {
        val all = store.transaction { tx ->
            tx.requireApp(appId)
            tx.putFacts(appId, tx.facts(appId).copy(notificationsOn = on))
            tx.notifications(appId)
        }
        val notifier = outside?.notifier ?: return
        if (on) setAgain(appId) else for (notification in all) notifier.cancel(appId, notification.id)
    }

    /**
     * Sets every alarm again from the saved rows: after the phone restarted, the platform was updated or the time or
     * time zone changed, which all lose alarms. A repeating one that was missed moves on to its next time. A single
     * one that was missed stays due, so it is shown late and not lost.
     *
     * @param appId null for every app.
     */
    suspend fun setAgain(appId: String? = null) {
        val outside = outside ?: return
        val now = now(outside)
        val zone = outside.zone()
        val all = store.transaction { tx ->
            tx.notifications(appId).filter { tx.facts(it.appId).notificationsOn }.map { notification ->
                val time = localTime(notification.nextAt) ?: now
                if (notification.repeat == Repeat.NONE || notification.nextAtMillis(zone) > clock.wallMillis())
                    notification
                else notification.copy(nextAt = after(time, notification.repeat, zone).toString()).also {
                    tx.putNotification(it)
                }
            }
        }
        for (notification in all) post(notification.appId) { it.schedule(notification) }
    }

    /** Called after the transaction that removed the app. Waits for whatever is being shown for it, then takes all of it away. */
    suspend fun removed(appId: String) = posting.withLock {
        try {
            outside?.notifier?.forget(appId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report("Notifications", e)
            // The rows are gone, so an alarm that is left shows nothing.
        }
    }

    private fun now(outside: Outside) =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(clock.wallMillis()), outside.zone())

    /** When a new notification is due first, or null when its time is not allowed. */
    private fun first(at: LocalDateTime, repeat: Repeat, now: LocalDateTime, zone: ZoneId): LocalDateTime? {
        // As a moment. In the hour that comes twice, a time can read as later on the clock and still be over.
        val ahead = at.atZone(zone).toInstant().toEpochMilli() > clock.wallMillis()
        return when {
            at.isAfter(now.plusDays(MAX_DAYS)) -> null
            repeat == Repeat.NONE -> at.takeIf { ahead }
            // A repeating one may name a time that has passed today. It starts at its next turn.
            at.isBefore(now.minusDays(MAX_DAYS)) -> null
            ahead -> at
            else -> after(at, repeat, zone)
        }
    }

    /**
     * The first turn that is still ahead, counted on from [from]. Ahead as a moment, not as a time on the clock: in
     * the hour that comes twice when the clock is set back, a turn must not come twice, and a repeat always moves
     * forward.
     */
    private fun after(from: LocalDateTime, repeat: Repeat, zone: ZoneId): LocalDateTime {
        val step = if (repeat == Repeat.WEEKLY) 7L else 1L
        val now = clock.wallMillis()
        var next = from
        while (next.atZone(zone).toInstant().toEpochMilli() <= now) next = next.plusDays(step)
        return next
    }

    private fun id(params: JsonObject): String = params.text("id")?.takeIf { ID.matches(it) }
        ?: refuse(RefusalCode.INVALID_INPUT, "\"id\" must be 1 to 64 letters, digits, \"_\" or \"-\".")

    private fun localTime(text: String): LocalDateTime? = try {
        LocalDateTime.parse(text)
    } catch (_: Exception) {
        null
    }

    private fun AppNotification.toJson() = buildJsonObject {
        put("id", id)
        put("text", text)
        put("at", at)
        put("repeat", repeat.name.lowercase())
        put("nextAt", nextAt)
    }

    private fun wrongTime(): Nothing =
        refuse(RefusalCode.INVALID_INPUT, "\"at\" must be a local time such as 2026-07-16T20:00.")

    private fun unsupported(): Nothing =
        refuse(RefusalCode.PHONE_UNSUPPORTED, "This version of MiniApps can't do that.")

    companion object {
        const val MAX_SCHEDULED = 20
        const val MAX_SHOWN = 6
        const val MAX_TEXT = 120
        const val MAX_DAYS = 366L
        const val WHAT = "notifications"
        private val ID = Regex("[A-Za-z0-9_-]{1,64}")
        private val AT = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}""")
    }
}
