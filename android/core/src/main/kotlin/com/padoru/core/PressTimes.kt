package com.padoru.core

/**
 * Remembers when the last button was touched and when it was sent, for the PC's latency test. It says how long ago that
 * was, so the PC needs no clock in common with the phone. Safe to call from any thread.
 *
 * @param clock Milliseconds, by the same clock as Android's touches.
 */
class PressTimes(private val clock: () -> Double = { System.nanoTime() / 1e6 }) {
    private var held = GamepadState()
    private var touchedMs: Double? = null
    private var sentMs: Double? = null

    /** What's held now, and when that was touched. */
    @Synchronized fun held(state: GamepadState, touchedMs: Long) {
        val isPress = (state.parts - held.parts.toSet()).any { it !is Action.Stick }
        held = state
        if (!isPress) return
        this.touchedMs = touchedMs.toDouble()
        sentMs = null
    }

    /** Call this right after sending what's held. */
    @Synchronized fun sent() {
        if (sentMs == null) sentMs = clock()
    }

    /**
     * From the touch until it was sent, in steps of 0.5 ms (5 bits), and until now, in steps of 0.25 ms (11 bits). Both 0 if
     * there was no press lately.
     */
    @Synchronized fun said(): ByteArray {
        val touched = touchedMs
        val sent = sentMs
        val ago = if (touched == null || sent == null) 0 else ((clock() - touched) * 4).toInt().coerceAtLeast(1)
        if (touched == null || sent == null || ago > MAX_AGO) return ByteArray(SIZE)
        val both = (ago shl WAIT_BITS) or ((sent - touched) * 2).toInt().coerceIn(0, MAX_WAIT)
        return byteArrayOf(both.toByte(), (both shr 8).toByte())
    }

    companion object {
        const val SIZE = 2
        private const val WAIT_BITS = 5
        private const val MAX_WAIT = 31
        private const val MAX_AGO = 2047
    }
}
