package com.padoru.core

/** When to call the PC again over Bluetooth: soon at first, then less and less often, as it may be asleep or out of range. */
class Redial {
    private var failures = 0
    private var isOpen = false

    /** Something is there that can fail: a call, or a connection. */
    fun called() {
        isOpen = true
    }

    /** How long to wait before the next call. Null if this failure was already counted, as Android tends to say it twice. */
    fun failed(): Long? {
        if (!isOpen) return null
        isOpen = false
        return WAITS_MS[failures].also { failures = (failures + 1).coerceAtMost(WAITS_MS.lastIndex) }
    }

    fun reset() {
        failures = 0
        isOpen = false
    }

    private companion object {
        /** Windows refuses a call that comes too soon after the last connection, so the first ones follow quickly. */
        val WAITS_MS = longArrayOf(1_000, 3_000, 6_000, 12_000, 20_000)
    }
}
