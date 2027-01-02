package com.padoru.core

/** A way of getting controller input to the PC. */
interface GamepadTransport {
    fun start()

    /** @param touchedMs When that was touched, by Android's uptime. */
    fun send(state: GamepadState, touchedMs: Long)

    fun stop()
}
