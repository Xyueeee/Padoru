package com.padoru.core

/**
 * Turns what's pressed into steps, for [blocksOf]. The time starts with the first press.
 *
 * @param longestMs How long it can be.
 * @param most How many blocks it can become.
 */
class MacroRecorder(val longestMs: Int = Macro.LONGEST_MS, private val most: Int = Macro.MOST_BLOCKS) {
    private class Held(val startMs: Int, val points: MutableList<Point>)

    private val steps = mutableListOf<Step>()
    private val held = LinkedHashMap<Action, Held>()
    private var firstMs: Long? = null

    val hasStarted get() = firstMs != null

    fun lengthMs(now: Long): Int = firstMs?.let { (now - it).coerceAtMost(longestMs.toLong()).toInt() } ?: 0

    /** Whether there's no room for more, so that it should stop. */
    fun isFull(now: Long) = lengthMs(now) >= longestMs || MOST_EACH * (steps.size + held.size + 1) > most && blocks(now) > most - MOST_EACH

    private fun blocks(now: Long) = blocksOf(steps + held.map { (part, it) -> Step(part, it.startMs, lengthMs(now) - it.startMs + 1) }).size

    fun add(state: GamepadState, now: Long, extras: Set<Int> = emptySet()) {
        val parts = state.parts + extras.map(Action::Extra)
        if (firstMs == null) firstMs = if (parts.isEmpty()) return else now
        val at = lengthMs(now)
        for (gone in held.keys - parts.toSet()) end(gone, at)
        for (part in parts) {
            if (part !in held && !isFull(now)) held[part] = Held(at, mutableListOf())
            held[part]?.let { point(part, state, at - it.startMs)?.let(it.points::put) }
        }
    }

    private fun point(part: Action, state: GamepadState, at: Int) = when (part) {
        is Action.Trigger -> Point(at, if (part.left) state.leftTrigger else state.rightTrigger)
        is Action.Stick -> if (part.left) Point(at, state.leftX, state.leftY) else Point(at, state.rightX, state.rightY)
        else -> null
    }

    private fun end(part: Action, at: Int) {
        val it = held.remove(part) ?: return
        steps += Step(part, it.startMs, (at - it.startMs).coerceAtLeast(1), if (part is Action.Trigger && it.points.all { it.x == 1f }) emptyList() else it.points)
    }

    /** What was done until now. What's still held ends here. */
    fun stop(now: Long): List<Step> {
        for (part in held.keys.toList()) end(part, lengthMs(now))
        return steps.sortedBy { it.startMs }
    }

    private companion object {
        /** Blocks for one press: a wait before both the press and the release. */
        const val MOST_EACH = 4
    }
}

/** Only if it's somewhere else. The newest place counts, but there's no more than one every [Macro.GLIDE_MS] after the first. */
private fun MutableList<Point>.put(new: Point) {
    val last = lastOrNull()
    if (last != null && last.x == new.x && last.y == new.y) return
    if (last != null && size > 1 && new.atMs - last.atMs < Macro.GLIDE_MS) set(lastIndex, new.copy(atMs = last.atMs)) else add(new)
}
