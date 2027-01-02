package com.padoru.core

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * What the fingers do.
 *
 * @property state Everything that's held, also what has turbo.
 * @property turbo Which of its [parts] are only held by what has turbo, and how often a second they're pressed.
 * @property extras The numbers of the extra keys that are held.
 * @property isTurbo Whether the turbo button is held.
 * @property always What of [turbo] doesn't need the turbo button to be on.
 * @property feels What's felt each time that turbo presses it again.
 */
data class Touched(
    val state: GamepadState = GamepadState(),
    val turbo: Map<Action, Int> = emptyMap(),
    val extras: Set<Int> = emptySet(),
    val isTurbo: Boolean = false,
    val always: Set<Action> = emptySet(),
    val feels: Map<Action, Strength> = emptyMap(),
)

/**
 * Between the fingers and the connection: what's touched goes in, and what the game gets comes out. That's the same unless
 * there's turbo or a macro. Then, [tick] has to be called at [nextMs].
 */
class InputEngine {
    private var profile: Profile? = null
    private var macros = emptyMap<String, Macro>()
    private var combinations = Combinations(emptyList())

    /** What the turbo button turns on and off. */
    var isTurboOn = false
        private set

    /** Call this first, and for each change. */
    fun use(profile: Profile, macros: Map<String, Macro> = emptyMap()) {
        if (this.profile == profile && this.macros == macros) return
        if (this.profile != profile) isTurboOn = false
        stop()
        this.profile = profile
        this.macros = macros
        val starts = profile.starts.filter { it.isOn && it.isCombination && it.macro in macros }
        combinations = Combinations(starts.map { it.by }, starts.filter { it.isTogether }.map { it.by }.toSet())
    }

    /** One button that's pressed again and again. */
    private class Pulse(val rate: Int, now: Long) {
        private val halfMs = 500.0 / rate
        private var planned = now + halfMs
        private var sinceMs = now
        var isOn = true
            private set

        /** What was held last. */
        var held = GamepadState()
        val nextMs get() = ceil(planned).toLong()

        /** When it may end. */
        val enoughMs get() = sinceMs + LEAST_MS

        /** Returns whether it changed. */
        fun tick(now: Long): Boolean {
            if (now < nextMs) return false
            isOn = !isOn
            sinceMs = now
            planned = max(planned + halfMs, (now + LEAST_MS).toDouble()) // A late one isn't made up for, or the next would be too short.
            return true
        }
    }

    private var touched = Touched()
    private var felt = Strength.OFF
    private val pulses = mutableMapOf<Action, Pulse>()
    private val playing = mutableListOf<Playing>()

    /** Those that were let go of too early for a game to notice them. */
    private val ending = mutableMapOf<Action, Pulse>()

    /** What to feel since the last call. The hardest one counts. */
    fun takeFelt() = felt.also { felt = Strength.OFF }

    /** What to light up. */
    var lit = GamepadState()
        private set
    val litExtras: Set<Int> get() = touched.extras + playing.flatMap { it.start.by }.filterIsInstance<Action.Extra>().map { it.number } + playing.flatMap { it.keys(now) }

    /** The macro that the player started, whichever it started meanwhile. Null if none goes on. */
    val running get() = playing.firstOrNull()?.let { macros[it.root.macro] }

    /** When to call [tick]. Null if nothing changes until the next [touch]. */
    fun nextMs(): Long? = (pulses.values.map { it.nextMs } + ending.values.map { it.enoughMs } + playing.map(::nextOf) + listOfNotNull(combinations.nextMs)).minOrNull()

    /**
     * A macro that's going on.
     *
     * @property root What the player did to start it, maybe by way of other macros.
     */
    private class Playing(val macro: Macro, val start: Start, val beganMs: Long, val root: Start, startedByMacro: Boolean) {
        /** Whether macros keep this going, so that only the player can end it for sure. */
        var isChained = startedByMacro
            private set

        /** The extra keys it held last. */
        var heldKeys = emptySet<Int>()

        /** Whether a macro pressed its key meanwhile, maybe itself, so that it starts over at its end. */
        var isAgain = false
        private val isLoop = start.run != Run.ONCE
        private var sinceMs = beganMs
        private fun at(now: Long) = (now - sinceMs).toInt()

        fun state(now: Long) = macro.at(at(now))
        fun keys(now: Long) = macro.extrasAt(at(now))

        fun nextMs(now: Long) = sinceMs + (macro.next(at(now)) ?: (macro.lengthMs + LEAST_MS.toInt()))

        /** Starts over if it should. Returns whether it goes on. */
        fun goOn(now: Long): Boolean {
            if (!isLoop && !isAgain) return at(now) < macro.lengthMs
            val round = macro.lengthMs + LEAST_MS // With a gap, or what's held at both ends would be one press.
            if (at(now) < round) return true
            sinceMs = if (at(now) < 2 * round) sinceMs + round else now
            heldKeys = emptySet()
            if (isAgain) isChained = true
            isAgain = false
            return true
        }
    }

    private fun isHeld(it: Playing) = if (it.start.isCombination) combinations.isHeld(it.start.by) else it.start.by.all { key ->
        key is Action.Extra && (key.number in touched.extras || playing.any { other -> other !== it && key.number in other.keys(now) })
    }

    private fun isLetGo(it: Playing) = it.start.run == Run.WHILE_HELD && !isHeld(it)

    private fun nextOf(it: Playing): Long = it.nextMs(now).let { next -> if (isLetGo(it)) min(next, it.beganMs + LEAST_MS) else next }

    private var now = 0L

    /** @param from The macro that pressed the key. Null if that was the player. */
    private fun begin(by: Set<Action>, now: Long, from: Playing? = null) {
        val start = profile?.startOf(by)?.takeIf { it.isOn } ?: return
        val macro = macros[start.macro]?.takeIf { it.steps.isNotEmpty() } ?: return
        // Or macros that start each other could never be stopped.
        val chain = if (from == null) playing.find { it.isChained && (it.start == start || it.root == start) } else null
        if (chain != null) {
            playing.removeAll { it.root == chain.root }
            return
        }
        val before = playing.find { it.start == start }
        when {
            before == null -> playing += Playing(macro, start, now, from?.root ?: start, startedByMacro = from != null)
            from != null && start.run == Run.ONCE -> before.isAgain = true
            before === from -> Unit // It starts over by itself.
            start.run == Run.UNTIL_PRESSED_AGAIN -> playing -= before
        }
    }

    /** What macros press can start others, which can press something right away. */
    private fun beginByMacros(now: Long) {
        repeat(ExtraKey.MOST) { // As macros can also start and stop each other at the same moment, forever.
            val pressing = playing.filter { it.keys(now) != it.heldKeys }
            if (pressing.isEmpty()) return
            for (it in pressing) {
                val pressed = it.keys(now) - it.heldKeys
                it.heldKeys = it.keys(now)
                for (number in pressed) begin(setOf(Action.Extra(number)), now, it)
            }
        }
    }

    fun touch(new: Touched, now: Long): GamepadState {
        if (new.isTurbo && !touched.isTurbo && profile?.hasTurboButton == true) isTurboOn = !isTurboOn
        val pressed = new.extras - touched.extras
        touched = new
        for (number in pressed) begin(setOf(Action.Extra(number)), now)
        return tick(now)
    }

    fun tick(now: Long): GamepadState {
        this.now = now
        val free = combinations.touch(touched.state, now)
        for (by in combinations.takeStarted()) begin(by, now)
        val over = playing.filter { !it.goOn(now) || isLetGo(it) && now >= it.beganMs + LEAST_MS }
        playing.removeAll(over)
        beginByMacros(now)
        val turbo = if (isTurboOn || profile?.hasTurboButton != true) touched.turbo else touched.turbo.filterKeys { it in touched.always }
        val held = free.parts
        val rates = turbo.filterKeys { it in held }
        for (part in pulses.keys - rates.keys) {
            val pulse = pulses.remove(part)!!
            if (pulse.isOn && part !in held) ending[part] = pulse
        }
        if (free.dpad != Dpad.NEUTRAL) ending.keys.removeAll { it is Action.Arrow } // The thumb goes another way now.
        for ((part, rate) in rates) {
            ending -= part
            pulses.getOrPut(part) { together(part, rate) ?: Pulse(rate, now) }.run {
                if (tick(now) && isOn) felt = maxOf(felt, touched.feels[part] ?: Strength.OFF)
                this.held = free
            }
        }
        ending.values.removeAll { now >= it.enoughMs }
        val pulsed = pulses.filterValues { !it.isOn }.keys.fold(free) { state, it -> state.without(it) }
        val byHand = ending.entries.fold(pulsed) { state, (part, pulse) -> state.withPart(part, pulse.held) }
        val byMacros = playing.fold(GamepadState()) { state, it -> state.with(it.state(now)) }
        // What waits for the rest of a combination is lit at once, as the finger is there.
        lit = (if (profile?.blinks == false) touched.state else combinations.hidden.fold(byHand) { state, it -> state.withPart(it, touched.state) }).with(byMacros)
        return byHand.with(byMacros)
    }

    /** Two directions are one way to go, so they're pressed at the same time. */
    private fun together(part: Action, rate: Int) = if (part is Action.Arrow) pulses.entries.find { it.key is Action.Arrow && it.value.rate == rate }?.value else null

    /** Ends every macro. What the fingers hold stays, but a key that is still held only starts one again when it's pressed again. */
    fun stopMacros(now: Long): GamepadState {
        playing.clear()
        return tick(now)
    }

    /** Lets go of everything right now. Turbo stays switched on, as that alone doesn't press anything. */
    fun stop(): GamepadState {
        touched = Touched()
        lit = touched.state
        combinations.stop()
        playing.clear()
        pulses.clear()
        ending.clear()
        felt = Strength.OFF
        return touched.state
    }

    private companion object {
        /** For each press and each gap. Games look about 60 times a second, and a lost Wi-Fi message is repeated after 20 ms. */
        const val LEAST_MS = 33L
    }
}
