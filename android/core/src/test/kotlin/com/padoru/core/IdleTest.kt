package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Test

class IdleTest {
    private val idle = Idle()

    @Test fun `nobody plays until something is pressed`() {
        idle.update(GamepadState(), 0)
        assertEquals(true, idle.isIdle(0))
    }

    @Test fun `it takes 10 seconds after letting go`() {
        idle.update(GamepadState(buttons = setOf(Button.A)), 0)
        assertEquals(false, idle.isIdle(60_000)) // Still held.
        idle.update(GamepadState(), 60_000)
        assertEquals(false, idle.isIdle(69_999))
        assertEquals(true, idle.isIdle(70_000))
    }

    @Test fun `a stick counts too`() {
        idle.update(GamepadState(leftX = 0.1f), 0)
        assertEquals(false, idle.isIdle(20_000))
    }

    @Test fun `forgets it when starting over`() {
        idle.update(GamepadState(buttons = setOf(Button.A)), 0)
        idle.reset()
        assertEquals(true, idle.isIdle(1))
    }
}
