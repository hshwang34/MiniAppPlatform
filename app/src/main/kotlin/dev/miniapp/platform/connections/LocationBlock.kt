package dev.miniapp.platform.connections

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.miniapp.core.PhoneBlock
import dev.miniapp.core.PhoneRequest
import dev.miniapp.core.Reply
import java.math.RoundingMode
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One position as Android gave it.
 *
 * @property ageMillis how long ago it was found, by the phone's own running time and not by the clock on the wall,
 * which the person can set.
 */
internal data class Fix(val latitude: Double, val longitude: Double, val accuracyMeters: Float, val ageMillis: Long)

/** Android's location service, behind what the block needs of it, so that the rules can be tested without a phone. */
internal interface PhoneLocation {
    /** Android's own switch for location. */
    val switchedOn: Boolean

    /** The sources this phone has, whether they are on or not. */
    fun sources(): Set<String>

    fun isOn(source: String): Boolean

    /** A new position from [source], or null when none came within [waitMillis]. Cancelling it stops the phone listening. */
    suspend fun fresh(source: String, waitMillis: Long): Fix?

    /** The last position Android itself remembers from [source], or null. */
    fun last(source: String): Fix?
}

/**
 * Android's question about location, for the whole of MiniApps. It comes only after the person said yes to the
 * platform's own question for an app, and the screen that is in front shows it. Only the approximate permission is
 * ever asked for, and the app declares no other.
 *
 * Nothing is noted about earlier answers. Whenever the permission is missing, Android is asked: after "only this
 * time" ran out, after a question that was swiped away, and after Android took an unused permission back, it shows
 * its question again. After a real no it shows nothing and answers no at once, and then the access screen leads to
 * the phone's settings.
 */
@Singleton
class LocationPermission internal constructor(
    private val isGranted: () -> Boolean,
    private val waitMillis: Long = WAIT_MILLIS,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        {
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        },
    )

    /** Set while Android's question should be on the screen. Every call that needs the answer waits for this one. */
    internal val asking = MutableStateFlow<CompletableDeferred<Boolean>?>(null)

    val granted: Boolean get() = isGranted()

    /** The screen says what Android answered. */
    internal fun answered(granted: Boolean) {
        asking.value?.complete(granted)
    }

    /**
     * Whether Android lets MiniApps read the approximate position, after asking the person if it has to. False when
     * no screen is there to ask on.
     */
    internal suspend fun ask(): Boolean {
        if (granted) return true
        if (asking.subscriptionCount.value == 0) return false
        val mine = CompletableDeferred<Boolean>()
        // One question for all who wait. A second call joins the first instead of hearing "off" while the person decides.
        val answer = asking.updateAndGet { it ?: mine }!!
        // A caller that is cancelled leaves the question standing, so a late answer still reaches the others.
        withTimeoutOrNull(waitMillis) { answer.await() }
        asking.compareAndSet(answer, null)
        // What Android says now, and not what the screen reported: a yes that came late counts too.
        return granted
    }

    internal companion object {
        /** After this a question that nobody answered is taken to be gone, so that a later call can ask again. */
        const val WAIT_MILLIS = 60_000L
    }
}

/**
 * The location block: roughly where the phone is, once, for the app that is open. The gateway has checked the app's
 * right before it asks here, and it asks only for a screen that the person can see.
 *
 * - Android is asked for its approximate permission only, and only here: after the platform's own yes.
 * - Every position is rounded again to two decimals, whatever Android gave.
 * - "No position yet" is an answer and not a failure. Every position says when it was found.
 * - An app gets positions from one source only, the one that gave its first. Android blurs the same place to different
 *   points for different sources, and an app that could ask two would learn more than "approximate" allows.
 * - Nothing is kept here. An older position is only what Android itself still remembers.
 */
internal class LocationBlock(
    private val phone: PhoneLocation,
    private val permission: LocationPermission,
    private val now: () -> Long = System::currentTimeMillis,
    private val waitMillis: Long = WAIT_MILLIS,
) : PhoneBlock {
    /** Android's question takes as long as the person needs, so the gateway doesn't count it as part of the call. */
    override suspend fun prepare(request: PhoneRequest) {
        if (request.operation == CURRENT && ORDER.any { it in phone.sources() }) permission.ask()
    }

    override suspend fun answer(request: PhoneRequest): Reply {
        if (request.operation != CURRENT) return Reply.Unsupported
        val sources = ORDER.filter { it in phone.sources() }
        if (sources.isEmpty()) return Reply.Unsupported
        if (!permission.granted || !phone.switchedOn) return Reply.SettingOff
        val kept = request.kept
        val source = when {
            // The first that is on. It is kept with the first position it gives.
            kept == null -> sources.firstOrNull(phone::isOn) ?: return Reply.SettingOff
            // The source this app had before, and no other while the phone has it.
            kept in sources -> kept
            // The phone lost it, with an update for example. Then always the same one in its place, whether it is on
            // or not, so that the app still can't pick between two.
            else -> sources.first()
        }
        // Off is the phone's setting, which the person can change. It is not "no position yet".
        if (!phone.isOn(source)) return Reply.SettingOff
        val fix = phone.fresh(source, waitMillis) ?: phone.last(source)?.takeIf { it.ageMillis <= MAX_AGE_MILLIS }
        return if (fix == null) Reply.Ok(NONE) else Reply.Ok(position(fix, now()), keep = source)
    }

    internal companion object {
        const val CURRENT = "current"

        /** The gateway ends a call after ten seconds. */
        const val WAIT_MILLIS = 8_000L

        /** With approximate access Android gives a new position only about every ten minutes. Older than this is no position. */
        const val MAX_AGE_MILLIS = 60 * 60 * 1000L

        /** The combined source first, where a phone has it. */
        val ORDER =
            listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        val NONE = JsonObject(emptyMap())

        private const val MIN_ACCURACY = 1_000
        private const val MAX_ACCURACY = 100_000

        /** What an app gets: two decimals, which is about a kilometre, and never a time that is still to come. */
        fun position(fix: Fix, now: Long): JsonObject = buildJsonObject {
            put("latitude", rounded(fix.latitude.coerceIn(-90.0, 90.0)))
            put("longitude", rounded(fix.longitude.coerceIn(-180.0, 180.0)))
            val accuracy = if (fix.accuracyMeters.isFinite()) ceil(fix.accuracyMeters).toInt() else MAX_ACCURACY
            put("accuracyMeters", accuracy.coerceIn(MIN_ACCURACY, MAX_ACCURACY))
            // To the second. The fraction would say nothing an app needs.
            put("at", Instant.ofEpochSecond((now - fix.ageMillis.coerceAtLeast(0)).coerceAtLeast(0) / 1000).toString())
        }

        private fun rounded(value: Double) = value.toBigDecimal().setScale(2, RoundingMode.HALF_EVEN).toDouble()
    }
}

/**
 * Waits for one answer that Android gives through a callback, for [waitMillis] at most. When the wait is cancelled or
 * runs out, Android is told through the signal, so that nothing stays registered and listening.
 */
internal suspend fun <T : Any> awaitOnce(waitMillis: Long, start: (CancellationSignal, (T?) -> Unit) -> Unit): T? =
    withTimeoutOrNull(waitMillis) {
        suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            waiting.invokeOnCancellation { signal.cancel() }
            try {
                start(signal) { found -> if (waiting.isActive) waiting.resume(found) }
            } catch (_: Exception) {
                if (waiting.isActive) waiting.resume(null)
            }
        }
    }

/** Android's own location service. No Google library, so an open-source build is complete. */
internal class AndroidLocation(private val context: Context) : PhoneLocation {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    override val switchedOn: Boolean get() = manager?.isLocationEnabled == true

    override fun sources(): Set<String> = LocationBlock.ORDER.filter { manager?.hasProvider(it) == true }.toSet()

    override fun isOn(source: String): Boolean = try {
        manager?.isProviderEnabled(source) == true
    } catch (_: Exception) {
        false
    }

    // The block looks at the permission before it comes here. If it was taken away in between, there is no position.
    @SuppressLint("MissingPermission")
    override suspend fun fresh(source: String, waitMillis: Long): Fix? =
        awaitOnce<Location>(waitMillis) { signal, found ->
            manager!!.getCurrentLocation(source, signal, context.mainExecutor) { found(it) }
        }?.toFix()

    @SuppressLint("MissingPermission")
    override fun last(source: String): Fix? = try {
        manager?.getLastKnownLocation(source)?.toFix()
    } catch (_: Exception) {
        null
    }

    private fun Location.toFix() = Fix(
        latitude,
        longitude,
        if (hasAccuracy()) accuracy else Float.NaN,
        ((SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000).coerceAtLeast(0),
    )
}
