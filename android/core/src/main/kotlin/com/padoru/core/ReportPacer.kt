package com.padoru.core

/**
 * Decides when to send. Changes of only sticks, or of triggers between their ends, are spaced out by
 * [intervalMs], so reports can't queue up in the radio and turn into lag. Unchanged state is repeated every [repeatMs], so a game opened mid-session learns where things are.
 */
class ReportPacer(private val intervalMs: Long, private val repeatMs: Long) {
    private var last: GamepadState? = null
    private var lastSentMs = 0L

    /** Milliseconds to wait before sending [state], where 0 means now. */
    fun delayFor(state: GamepadState, nowMs: Long): Long {
        val previous = last ?: return 0
        if (state.withoutMoves() != previous.withoutMoves()) return 0
        val gap = if (state == previous) repeatMs else intervalMs
        return (lastSentMs + gap - nowMs).coerceAtLeast(0)
    }

    fun sent(state: GamepadState, nowMs: Long) {
        last = state
        lastSentMs = nowMs
    }

    private fun GamepadState.withoutMoves() = copy(leftX = 0f, leftY = 0f, rightX = 0f, rightY = 0f, leftTrigger = end(leftTrigger), rightTrigger = end(rightTrigger))

    /** The same for everything in between. */
    private fun end(trigger: Float) = if (trigger > 0f && trigger < 1f) 0.5f else trigger
}
