package com.padoru.core

/** A way of getting controller input to the PC. */
interface GamepadTransport {
    fun start()
    fun send(state: GamepadState)
    fun stop()
}
