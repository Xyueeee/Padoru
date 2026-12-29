package com.padoru.core

/** Tells whether someone is playing right now, as that's a bad time to change the connection. */
class Idle {
    private var isHeld = false
    private var usedMs: Long? = null

    /** Call this with every change. */
    fun update(state: GamepadState, nowMs: Long) {
        isHeld = state != GamepadState()
        usedMs = if (isHeld || usedMs != null) nowMs else null
    }

    fun isIdle(nowMs: Long): Boolean = !isHeld && (usedMs?.let { nowMs - it >= IDLE_MS } ?: true)

    fun reset() {
        isHeld = false
        usedMs = null
    }

    private companion object {
        const val IDLE_MS = 10_000L
    }
}
