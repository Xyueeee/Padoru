package com.padoru.core

/**
 * Finds buttons that are held together to start something. Those that are pressed in the same moment are kept from the game. That
 * takes a short wait for each button that's in one of [all], as it isn't clear before that whether another one follows. What was
 * held before that stays with the game, as on controllers with a key for second functions.
 *
 * @param together Those of [all] that only start if all of it is pressed in the same moment.
 */
class Combinations(private val all: List<Set<Action>>, private val together: Set<Set<Action>> = emptySet()) {
    private val members = all.flatten().toSet()

    /** Until when each one waits for others. */
    private val waiting = LinkedHashMap<Action, Long>()

    /** Those that came through, and since when. */
    private val passed = HashMap<Action, Long>()

    /** Those that started something, until they're let go of. */
    private val used = mutableSetOf<Action>()

    /** Until when to hold those that were let go of too early for a game to notice them. */
    private val late = HashMap<Action, Long>()

    /** Where each one was when it was held last. */
    private val last = HashMap<Action, GamepadState>()
    private var started = mutableListOf<Set<Action>>()

    /** What's held, but not for the game. */
    val hidden: Set<Action> get() = waiting.keys + used

    /** When to call [touch] again, also if nothing changed. */
    val nextMs: Long? get() = (waiting.values + late.values).minOrNull()

    fun isHeld(combination: Set<Action>) = combination.all { it in used || it in passed }

    /** What was started since the last call. */
    fun takeStarted(): List<Set<Action>> = started.also { started = mutableListOf() }

    /** Returns what's left for the game. */
    fun touch(state: GamepadState, now: Long): GamepadState {
        if (members.isEmpty()) return state
        val held = state.parts.filter { it in members }.toSet()
        val gone = (waiting.keys + passed.keys) - held
        for (new in held - waiting.keys - passed.keys - used) waiting[new] = now + WAIT_MS
        start(now, isLast = gone.any { it in waiting })
        for (part in gone) {
            if (waiting.remove(part) != null) late[part] = now + LEAST_MS
            passed.remove(part)?.let { if (now < it + LEAST_MS) late[part] = it + LEAST_MS }
        }
        used.retainAll(held)
        for (part in waiting.filterValues { now >= it }.keys) {
            waiting -= part
            passed[part] = now
        }
        late.values.removeAll { now >= it }
        late -= held
        val left = late.keys.fold(hidden.fold(state) { rest, it -> rest.without(it) }) { rest, it -> rest.withPart(it, last.getValue(it)) }
        for (part in held) last[part] = state
        return left
    }

    /** @param isLast Whether one of them was let go of, so that waiting for more makes no sense. */
    private fun start(now: Long, isLast: Boolean) {
        fun isComplete(it: Set<Action>) = waiting.keys.containsAll(it) || it !in together && it.any(waiting::containsKey) && it.all { part -> part in waiting || part in passed }
        val complete = all.filter(::isComplete).maxByOrNull { it.size } ?: return
        val new = complete.filter(waiting::containsKey).toSet()
        val isMorePossible = all.any { it.size > complete.size && it.containsAll(complete) }
        if (isMorePossible && !isLast && new.none { now >= waiting.getValue(it) }) return
        waiting -= new
        used += new
        started += complete
    }

    fun stop() {
        for (all in listOf(waiting, passed, late, last)) all.clear()
        used.clear()
        started.clear()
    }

    private companion object {
        /** Two thumbs that mean the same moment are closer than that. Keyboards and mappers wait about as long. */
        const val WAIT_MS = 50L
        const val LEAST_MS = 33L
    }
}
