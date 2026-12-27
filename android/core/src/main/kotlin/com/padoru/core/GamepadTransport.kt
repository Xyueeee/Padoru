package com.padoru.core

/** A way of getting controller input to the PC. Bluetooth today; the PC companion app later. */
interface GamepadTransport {
    fun start()
    fun send(state: GamepadState)
    fun stop()
}
