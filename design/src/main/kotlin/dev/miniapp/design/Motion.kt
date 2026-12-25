package dev.miniapp.design

import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * How things move. See "Motion" in docs/design/DESIGN-SYSTEM.md. Springs are for things that travel, so that a second
 * tap can turn them around at any point. Timed fades are for things that only appear or change tone.
 */
object Motion {
    /** Fast out, slow in. */
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    private val ink = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)

    /** How far apart items of one group start, in milliseconds. At most [STAGGERED] items take turns. */
    const val STAGGER = 40
    const val STAGGERED = 5

    /** Pressed and selected states. */
    fun <T> tap(delay: Int = 0): FiniteAnimationSpec<T> = tween(MotionMillis.TAP, delay, standard)

    /** Fades, and anything that changes without traveling. */
    fun <T> move(delay: Int = 0): FiniteAnimationSpec<T> = tween(MotionMillis.MOVE, delay, standard)

    /** A draft becoming real, and a drawing that sketches itself. Once. */
    fun <T> inkIn(delay: Int = 0): FiniteAnimationSpec<T> = tween(MotionMillis.INK_IN, delay, ink)

    /** What travels: screens, sheets, tiles, the mark in the bar. It never overshoots. */
    fun <T> settle(threshold: T? = null): FiniteAnimationSpec<T> = spring(1f, 380f, threshold)

    /** An arrival worth noticing, such as a new tile. It overshoots a little, once. */
    fun <T> lively(threshold: T? = null): FiniteAnimationSpec<T> = spring(0.8f, 380f, threshold)
}

/** Whether "Remove animations" is on in Android. Then the final state appears at once and nothing takes turns. */
@Composable
fun reducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** The few touches that are felt. Android leaves them out when the person turned touch feedback off. */
class Haptics internal constructor(private val view: View) {
    /** A choice was picked. */
    fun tick() = feel(HapticFeedbackConstants.CLOCK_TICK)

    /** Something was saved, installed or undone. */
    fun confirm() = feel(HapticFeedbackConstants.CONFIRM)

    /** It could not be done, or it needs a decision. */
    fun reject() = feel(HapticFeedbackConstants.REJECT)

    /** A tile was picked up. */
    fun lift() = feel(HapticFeedbackConstants.LONG_PRESS)

    private fun feel(what: Int) {
        view.performHapticFeedback(what)
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}
