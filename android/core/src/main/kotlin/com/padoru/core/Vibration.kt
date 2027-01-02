package com.padoru.core

import kotlin.math.min
import kotlin.math.roundToInt

/** How hard the phone vibrates. */
enum class Strength { OFF, LIGHT, MEDIUM, STRONG }

/** What the phone makes of the game's rumble. Games only say how hard each of two motors runs, so the rest is up to the phone. */
enum class RumbleStyle {
    OFF,

    /** As long and as hard as the game wants it. */
    FOLLOW,

    /** Short beats meanwhile, slower for the large motor. */
    PULSES,

    /** Only once when it starts or gets a lot stronger. */
    BUMPS,
}

data class Rumble(val style: RumbleStyle = RumbleStyle.FOLLOW, val strength: Strength = Strength.MEDIUM)

/**
 * Decides what the phone's motor does. A new vibration always ends the one before, so the presses and the game's rumble have to
 * go through the same one of these.
 *
 * @param hasStrength Whether this phone can vibrate weaker. Otherwise, there's only on and off.
 */
class Vibration(private val hasStrength: Boolean) {

    /** For how many milliseconds each step takes, and how hard it is, from 0 to 255. From step [repeat] on, it goes on forever, or never if that's -1. */
    data class Pattern(val timings: List<Long>, val strengths: List<Int>, val repeat: Int = -1)

    sealed interface Order {
        /** @property press What it is if it's nothing but a press, as phones have better ones of their own. */
        data class Play(val pattern: Pattern, val press: Strength = Strength.OFF) : Order
        data object Stop : Order
    }

    /** What the motor should do for the game. */
    private data class Level(val hardness: Int, val isSlow: Boolean)

    var rumble = Rumble()
        set(value) {
            if (field == value) return
            field = value
            stop()
        }

    private var large = 0
    private var small = 0
    private var heardMs = 0L
    private var playing: Level? = null

    /** For bumps: the weakest since the last one. */
    private var lowest = 0

    /** Until then, nothing may replace what was just started. */
    private var busyMs = 0L

    /** What the game wants, from 0 to 255 each. The PC repeats this, or it ends after [SILENT_MS]. */
    fun hear(large: Int, small: Int, now: Long) {
        this.large = large
        this.small = small
        heardMs = now
    }

    /** Forgets what the game wanted. What's playing has to be ended too. */
    fun stop() {
        large = 0
        small = 0
        playing = null
        lowest = 0
        busyMs = 0
    }

    /** What has to change now, if anything. Call this after [hear], and again at [due]. */
    fun next(now: Long): Order? {
        if (now < busyMs) return null
        if (now - heardMs >= SILENT_MS) {
            large = 0
            small = 0
        }
        if (rumble.style == RumbleStyle.BUMPS) return bump(now)
        val wanted = wanted()
        if (wanted == playing) return null
        playing = wanted
        if (wanted == null) return Order.Stop
        busyMs = now + CHANGE_MS
        return Order.Play(going(wanted))
    }

    /** When to call [next] again. Null if that's only after the next [hear]. */
    fun due(now: Long): Long? = when {
        now < busyMs -> busyMs
        playing != null || lowest > 0 -> heardMs + SILENT_MS
        else -> null
    }

    /** Something was pressed. Rumble goes on after it. */
    fun press(strength: Strength, now: Long): Order? {
        if (strength == Strength.OFF) return null
        val ms = when (strength) {
            Strength.LIGHT -> if (hasStrength) 12L else 10L
            Strength.MEDIUM -> 20L
            else -> if (hasStrength) 30L else 40L
        }
        val hardness = if (hasStrength) PRESSES.getValue(strength) else FULL
        val wanted = playing
        if (wanted == null) {
            busyMs = now + ms
            return Order.Play(Pattern(listOf(ms), listOf(hardness)), strength)
        }
        busyMs = now + GAP_MS + ms + GAP_MS
        val after = going(wanted)
        return Order.Play(Pattern(listOf(GAP_MS, ms, GAP_MS) + after.timings, listOf(0, hardness, 0) + after.strengths, 3))
    }

    private fun bump(now: Long): Order? {
        val now255 = mixed()
        lowest = min(lowest, now255)
        if (now255 == 0 || lowest > 0 && now255 < lowest + STRONGER) return null
        lowest = now255
        busyMs = now + BUMP_APART_MS
        return Order.Play(Pattern(listOf(if (isSlow()) LONG_BUMP_MS else BUMP_MS), listOf(hardness(now255))))
    }

    private fun wanted(): Level? {
        val mixed = mixed()
        return when (rumble.style) {
            RumbleStyle.FOLLOW -> if (mixed == 0) null else Level(hardness(mixed), isSlow = false)
            RumbleStyle.PULSES -> if (mixed == 0) null else Level(hardness(mixed.coerceAtLeast(WEAKEST_PULSE)), isSlow())
            else -> null
        }
    }

    private fun going(level: Level) =
        if (rumble.style == RumbleStyle.PULSES) Pattern(listOf(BEAT_MS, if (level.isSlow) SLOW_GAP_MS else QUICK_GAP_MS), listOf(level.hardness, 0), 0)
        else Pattern(listOf(LONG_MS), listOf(level.hardness), 0)

    private fun isSlow() = large >= small

    /** Both motors on the one that phones have. The large one is felt more. The PC app's Rumble.cs has the same numbers. */
    private fun mixed(): Int {
        val mixed = min(FULL, (LARGE * large + SMALL * small).roundToInt())
        return if (!hasStrength && mixed < WEAKEST) 0 else if (mixed == 0 && large + small > 0) 1 else mixed
    }

    /** In steps, as restarting the motor for a change that nobody feels would be felt. */
    private fun hardness(mixed: Int): Int =
        if (!hasStrength) FULL else ((mixed * RUMBLES.getValue(rumble.strength) / STEP).roundToInt() * STEP).coerceIn(STEP, FULL)

    companion object {
        /** The PC repeats itself every 250 ms. */
        const val SILENT_MS = 800L
        const val LARGE = 0.8f
        const val SMALL = 0.33f
        private const val FULL = 255
        private const val STEP = 8

        /** Without strength control, less than this would be far too much. */
        private const val WEAKEST = 32
        private const val WEAKEST_PULSE = 96
        private const val CHANGE_MS = 40L

        /** On both sides of a press during rumble, or it wouldn't be felt. */
        private const val GAP_MS = 15L
        private const val LONG_MS = 10_000L
        private const val BEAT_MS = 45L
        private const val SLOW_GAP_MS = 110L
        private const val QUICK_GAP_MS = 45L
        private const val BUMP_MS = 50L
        private const val LONG_BUMP_MS = 90L
        private const val BUMP_APART_MS = 150L
        private const val STRONGER = 64
        private val PRESSES = mapOf(Strength.LIGHT to 90, Strength.MEDIUM to 170, Strength.STRONG to 255)
        private val RUMBLES = mapOf(Strength.LIGHT to 0.45f, Strength.MEDIUM to 0.75f, Strength.STRONG to 1f)
    }
}
