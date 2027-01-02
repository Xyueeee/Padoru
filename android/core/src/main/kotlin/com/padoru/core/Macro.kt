package com.padoru.core

import kotlin.math.max

/**
 * Where a stick or trigger is from [atMs] on, counted from the start of its [Step].
 *
 * @property x For a trigger, how far it's pulled, from 0 to 1.
 * @property glides Whether it moves there evenly from the point before. Otherwise it jumps.
 */
data class Point(val atMs: Int, val x: Float, val y: Float = 0f, val glides: Boolean = false)

/**
 * One thing that a [Macro] holds for a while.
 *
 * @property control One of [Macro.CONTROLS].
 * @property points Only for sticks and triggers. The first one is at the start. A trigger without any is pulled all the way.
 */
data class Step(val control: Action, val startMs: Int, val lengthMs: Int, val points: List<Point> = emptyList()) {
    val endMs get() = startMs + lengthMs

    /** What it does at [ms] after its start. */
    internal fun at(ms: Int): Point {
        val i = points.indexOfLast { it.atMs <= ms }.coerceAtLeast(0)
        val now = points.getOrNull(i) ?: return Point(0, 1f)
        val next = points.getOrNull(i + 1)?.takeIf { it.glides } ?: return now
        val part = (ms - now.atMs).toFloat() / (next.atMs - now.atMs)
        return Point(ms, now.x + (next.x - now.x) * part, now.y + (next.y - now.y) * part)
    }

    /** When that changes, or null if it stays. */
    internal fun next(ms: Int): Int? {
        val next = points.find { it.atMs > ms } ?: return null
        return if (next.glides) minOf(next.atMs, ms + Macro.GLIDE_MS) else next.atMs
    }
}

/** Something to do over time, started by a [Start]. */
data class Macro(val id: String, val name: String, val blocks: List<Block>) {
    private val course = Course(blocks)

    /** What the [blocks] come to, by when it starts. */
    val placed get() = course.placed
    val steps: List<Step> = placed.map { it.step }

    /** When each of the [blocks] starts. */
    val startsMs get() = course.startsMs
    val lengthMs get() = course.lengthMs

    /** What it holds at [ms] after its start. */
    fun at(ms: Int): GamepadState = steps.filter { ms >= it.startMs && ms < it.endMs }.fold(GamepadState()) { state, step ->
        val point = step.at(ms - step.startMs)
        when (val control = step.control) {
            is Action.Stick -> if (control.left) state.copy(leftX = point.x, leftY = point.y) else state.copy(rightX = point.x, rightY = point.y)
            else -> state.with(control, point.x)
        }
    }

    /** The numbers of the extra keys that it holds at [ms] after its start. */
    fun extrasAt(ms: Int): Set<Int> = steps.filter { ms >= it.startMs && ms < it.endMs }.mapNotNull { (it.control as? Action.Extra)?.number }.toSet()

    /** Both of them. */
    fun touchedAt(ms: Int) = Touched(at(ms), extras = extrasAt(ms))

    /** When that changes, or null once it's over. */
    fun next(ms: Int): Int? = steps.mapNotNull { step ->
        when {
            ms < step.startMs -> step.startMs
            ms < step.endMs -> minOf(step.endMs, step.next(ms - step.startMs)?.plus(step.startMs) ?: step.endMs)
            else -> null
        }
    }.minOrNull()

    companion object {
        const val LONGEST_MS = 60_000
        const val MOST_BLOCKS = 300

        /** For each block. A bit more than a recording can have. */
        const val MOST_POINTS = 4000

        /** How often a stick moves on while it glides, and while it's recorded. */
        const val GLIDE_MS = 16

        /** An extra key does what the layout has for it. */
        val CONTROLS = Action.PRESSED + Action.Stick(left = true) + Action.Stick(left = false) + (1..ExtraKey.MOST).map(Action::Extra)
    }
}

/** How a macro goes on once it's started. */
enum class Run { ONCE, WHILE_HELD, UNTIL_PRESSED_AGAIN }

/**
 * What starts a macro in a [Profile].
 *
 * @property by One [Action.Extra], or a combination of [COMBINED] from [Action.PRESSED], whichever buttons of the layout press them.
 * @property macro The id of a [Macro]. Nothing happens if it's gone.
 * @property isOn Otherwise, it's only kept for later.
 * @property isTogether Whether a combination has to be pressed in the same moment. Otherwise, some of it can be held before the rest is pressed.
 */
data class Start(val by: Set<Action>, val macro: String, val run: Run = Run.ONCE, val isOn: Boolean = true, val isTogether: Boolean = false) {
    val isCombination get() = by.size > 1

    companion object {
        val COMBINED = 2..4
    }
}

/** With what a macro holds as well. The player's sticks win, and everything else adds up. */
fun GamepadState.with(macro: GamepadState): GamepadState {
    val isLeftFree = leftX == 0f && leftY == 0f
    val isRightFree = rightX == 0f && rightY == 0f
    return GamepadState(
        buttons + macro.buttons,
        Dpad.of(dpad.arrows + macro.dpad.arrows),
        if (isLeftFree) macro.leftX else leftX,
        if (isLeftFree) macro.leftY else leftY,
        if (isRightFree) macro.rightX else rightX,
        if (isRightFree) macro.rightY else rightY,
        max(leftTrigger, macro.leftTrigger),
        max(rightTrigger, macro.rightTrigger),
    )
}
