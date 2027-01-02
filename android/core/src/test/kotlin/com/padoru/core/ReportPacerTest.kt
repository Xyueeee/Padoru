package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ReportPacerTest {
    private val pacer = ReportPacer(intervalMs = 8, repeatMs = 100)
    private val idle = GamepadState()

    @Test fun `first report goes out at once`() {
        assertEquals(0L, pacer.delayFor(idle, 1000))
    }

    /** A game opened after connecting knows nothing until a report arrives, and guesses half-pressed triggers. */
    @Test fun `unchanged state is repeated only now and then`() {
        pacer.sent(idle, 1000)
        assertEquals(100L, pacer.delayFor(idle, 1000))
        assertEquals(40L, pacer.delayFor(idle, 1060))
        assertEquals(0L, pacer.delayFor(idle, 1100))
    }

    @Test fun `stick movement waits out the interval`() {
        pacer.sent(idle, 1000)
        assertEquals(5L, pacer.delayFor(idle.copy(leftX = 0.5f), 1003))
        assertEquals(0L, pacer.delayFor(idle.copy(leftX = 0.5f), 1008))
    }

    @Test fun `button dpad and trigger changes never wait`() {
        pacer.sent(idle, 1000)
        assertEquals(0L, pacer.delayFor(idle.copy(buttons = setOf(Button.A)), 1001))
        assertEquals(0L, pacer.delayFor(idle.copy(dpad = Dpad.UP), 1001))
        assertEquals(0L, pacer.delayFor(idle.copy(rightTrigger = 1f), 1001))
    }

    /** They move as much as sticks do, so they'd queue up over Bluetooth too. */
    @Test fun `a trigger waits in between, but not at its ends`() {
        fun wait(from: Float, to: Float) = ReportPacer(intervalMs = 8, repeatMs = 100).run { sent(idle.copy(leftTrigger = from), 1000); delayFor(idle.copy(leftTrigger = to), 1003) }
        assertEquals(5L, wait(0.3f, 0.4f))
        assertEquals(5L, wait(0.99f, 0.01f))
        for ((from, to) in listOf(0f to 0.01f, 0.01f to 0f, 0.99f to 1f, 1f to 0.99f, 0f to 1f, 1f to 0f)) assertEquals("$from to $to", 0L, wait(from, to))
    }
}
