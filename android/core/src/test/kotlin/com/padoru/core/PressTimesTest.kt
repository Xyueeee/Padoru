package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PressTimesTest {
    private var now = 1000.0
    private val times = PressTimes { now }
    private val a = GamepadState(setOf(Button.A))

    /** Milliseconds from the touch until it was sent, and until now. */
    private fun said(): Pair<Double, Double>? {
        val (low, high) = times.said().map { it.toInt() and 0xff }
        val both = low or (high shl 8)
        return if (both == 0) null else (both and 31) / 2.0 to (both shr 5) / 4.0
    }

    @Test fun `says how long ago a press was touched, and how long it took to send it`() {
        assertEquals(null, said())
        times.held(a, 998)
        assertEquals("not sent yet", null, said())
        now = 1001.5
        times.sent()
        now = 1020.25
        assertEquals(3.5 to 22.25, said())
    }

    @Test fun `what's sent again doesn't count`() {
        times.held(a, 1000)
        now = 1002.0
        times.sent()
        now = 1015.0
        times.held(a.copy(leftX = 1f), 1014)
        times.sent()
        assertEquals("a stick isn't a press", 2.0 to 15.0, said())
        times.held(GamepadState(), 1015)
        times.sent()
        assertEquals("nor is letting go", 2.0 to 15.0, said())
        times.held(GamepadState(rightTrigger = 0.2f), 1015)
        assertEquals("the next press isn't sent yet", null, said())
        now = 1016.0
        times.sent()
        assertEquals(1.0 to 1.0, said())
        times.held(GamepadState(rightTrigger = 1f), 1016)
        assertEquals("the rest of a pull belongs to it", 1.0 to 1.0, said())
    }

    @Test fun `long waits stay within what fits`() {
        times.held(a, 1000)
        now = 1040.0
        times.sent()
        assertEquals("the total is still right", 15.5 to 40.0, said())
        now = 1511.0
        assertEquals(15.5 to 511.0, said())
        now = 1512.0
        assertEquals("too long ago", null, said())
    }

    @Test fun `a touch at this very moment still counts`() {
        times.held(a, 1000)
        times.sent()
        assertEquals(0.0 to 0.25, said())
    }
}
