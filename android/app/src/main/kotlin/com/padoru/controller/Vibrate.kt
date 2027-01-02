package com.padoru.controller

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import com.padoru.core.Rumble
import com.padoru.core.Strength
import com.padoru.core.Vibration
import com.padoru.core.Vibration.Order

/** The phone's motor, for presses and for the game's rumble. [Vibration] decides what it does. Only for the main thread. */
class Vibrate(context: Context) {
    @Suppress("DEPRECATION") // The replacement needs Android 12.
    private val motor = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    private val main = Handler(Looper.getMainLooper())
    private val look = Runnable(::next)

    /** Many tablets have none. */
    val isThere = motor.hasVibrator()
    val hasStrength = motor.hasAmplitudeControl()
    private val vibration = Vibration(hasStrength)

    /** Whether the phone's maker tuned some for its motor, which feel better than ours. */
    private val hasOwn = Build.VERSION.SDK_INT >= 30 && motor.areAllEffectsSupported(*OWN.values.toIntArray()) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES

    var rumble: Rumble
        get() = vibration.rumble
        set(value) {
            if (value == vibration.rumble) return
            stop()
            vibration.rumble = value
        }

    /** What the game wants, from 0 to 255 for each motor. */
    fun hear(large: Int, small: Int) {
        vibration.hear(large, small, SystemClock.uptimeMillis())
        next()
    }

    fun press(strength: Strength) {
        vibration.press(strength, SystemClock.uptimeMillis())?.let(::follow)
        lookAgain()
    }

    /** As if a game rumbled for a moment. */
    fun tryOut(rumble: Rumble) {
        stop()
        this.rumble = rumble
        hear(255, 100)
    }

    fun stop() {
        main.removeCallbacks(look)
        vibration.stop()
        motor.cancel()
    }

    private fun next() {
        vibration.next(SystemClock.uptimeMillis())?.let(::follow)
        lookAgain()
    }

    private fun lookAgain() {
        main.removeCallbacks(look)
        vibration.due(SystemClock.uptimeMillis())?.let { main.postAtTime(look, it) }
    }

    private fun follow(order: Order) = when (order) {
        Order.Stop -> motor.cancel()
        is Order.Play -> {
            val own = OWN[order.press]
            val pattern = order.pattern
            play(
                if (own != null && hasOwn && Build.VERSION.SDK_INT >= 29) VibrationEffect.createPredefined(own)
                else VibrationEffect.createWaveform(pattern.timings.toLongArray(), pattern.strengths.toIntArray(), pattern.repeat),
            )
        }
    }

    /** As part of a game and not as Android's touch feedback, so that Padoru's settings decide. */
    private fun play(effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= 33) motor.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
        else @Suppress("DEPRECATION") motor.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
    }

    private companion object {
        val OWN = mapOf(Strength.LIGHT to VibrationEffect.EFFECT_TICK, Strength.MEDIUM to VibrationEffect.EFFECT_CLICK, Strength.STRONG to VibrationEffect.EFFECT_HEAVY_CLICK)
    }
}
