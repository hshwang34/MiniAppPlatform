package dev.miniapp.platform.connections

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One position as Android gave it. */
internal data class Fix(val latitude: Double, val longitude: Double, val accuracyMeters: Float, val atMillis: Long)

/** Android's location service, behind what the block needs of it, so that the rules can be tested without a phone. */
internal interface PhoneLocation {
    /** Android's own switch for location. */
    val switchedOn: Boolean

    /** The sources this phone has, whether they are on or not. */
    fun sources(): Set<String>

    fun isOn(source: String): Boolean

    /** A new position from [source], or null when none came within [waitMillis]. */
    suspend fun fresh(source: String, waitMillis: Long): Fix?

    /** The last position Android itself remembers from [source], or null. */
    fun last(source: String): Fix?
}

/**
 * Android's question about location, asked for the whole of MiniApps and only once: after the person said yes to the
 * platform's own question for an app, never before. The screen that is in front shows it. Only the approximate
 * permission is ever asked for, and the app declares no other.
 */
@Singleton
class LocationPermission internal constructor(
    private val isGranted: () -> Boolean,
    private val asked: AskedBefore,
    private val waitMillis: Long = WAIT_MILLIS,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        { context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED },
        SavedAskedBefore(context),
    )

    /** Whether Android's question was shown before. It outlives the app's process. */
    internal interface AskedBefore {
        fun get(): Boolean
        fun set()
    }

    /** Set while Android's question should be on the screen. */
    internal val asking = MutableStateFlow<CompletableDeferred<Boolean>?>(null)

    val granted: Boolean get() = isGranted()

    /** False when the person said no, now or before, or when no screen is there to ask on. */
    internal suspend fun ask(): Boolean {
        if (granted) return true
        // Nobody is asked twice. The access screen says where to change it.
        if (asked.get() || asking.subscriptionCount.value == 0) return false
        val answer = CompletableDeferred<Boolean>()
        if (!asking.compareAndSet(null, answer)) return false
        // Noted before the answer: a question that was shown and left open was asked as well.
        asked.set()
        return try {
            withTimeoutOrNull(waitMillis) { answer.await() } == true && granted
        } finally {
            asking.compareAndSet(answer, null)
        }
    }

    private class SavedAskedBefore(context: Context) : AskedBefore {
        private val saved = context.getSharedPreferences("location-permission", Context.MODE_PRIVATE)
        override fun get() = saved.getBoolean("asked", false)
        override fun set() = saved.edit().putBoolean("asked", true).apply()
    }

    internal companion object {
        /** The gateway ends a call long before. This only takes away a question that nobody answered. */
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
    override suspend fun answer(request: PhoneRequest): Reply {
        if (request.operation != CURRENT) return Reply.Unsupported
        val sources = ORDER.filter { it in phone.sources() }
        if (sources.isEmpty()) return Reply.Unsupported
        val began = now()
        if (!permission.ask() || !phone.switchedOn) return Reply.SettingOff
        // The time that Android's question took is gone from the call, so the phone is waited for only for the rest.
        val wait = (waitMillis - (now() - began)).coerceIn(MIN_WAIT_MILLIS, waitMillis)
        // The source this app had before, and no other. Without one, the first that is on.
        val source = request.kept?.let { kept -> kept.takeIf { it in sources && phone.isOn(it) } ?: return Reply.Ok(NONE) }
            ?: sources.firstOrNull(phone::isOn) ?: return Reply.SettingOff
        val fix = phone.fresh(source, wait) ?: phone.last(source)?.takeIf { now() - it.atMillis <= MAX_AGE_MILLIS }
        return if (fix == null) Reply.Ok(NONE) else Reply.Ok(position(fix, now()), keep = source)
    }

    internal companion object {
        const val CURRENT = "current"

        /** The gateway ends a call after ten seconds. */
        const val WAIT_MILLIS = 8_000L
        const val MIN_WAIT_MILLIS = 500L

        /** With approximate access Android gives a new position only about every ten minutes. Older than this is no position. */
        const val MAX_AGE_MILLIS = 60 * 60 * 1000L

        /** The combined source first, where a phone has it. */
        val ORDER = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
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
            put("at", Instant.ofEpochSecond(minOf(fix.atMillis, now).coerceAtLeast(0) / 1000).toString())
        }

        private fun rounded(value: Double) = value.toBigDecimal().setScale(2, RoundingMode.HALF_EVEN).toDouble()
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

    // The block asks for the permission before it comes here. If it was taken away in between, there is no position.
    @SuppressLint("MissingPermission")
    override suspend fun fresh(source: String, waitMillis: Long): Fix? = withTimeoutOrNull(waitMillis) {
        suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            waiting.invokeOnCancellation { signal.cancel() }
            try {
                manager!!.getCurrentLocation(source, signal, context.mainExecutor) { found: Location? ->
                    if (waiting.isActive) waiting.resume(found?.toFix())
                }
            } catch (_: Exception) {
                if (waiting.isActive) waiting.resume(null)
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun last(source: String): Fix? = try {
        manager?.getLastKnownLocation(source)?.toFix()
    } catch (_: Exception) {
        null
    }

    private fun Location.toFix() = Fix(latitude, longitude, if (hasAccuracy()) accuracy else Float.NaN, time)
}
