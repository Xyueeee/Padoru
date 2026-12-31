package com.padoru.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaysTest {
    private val ways = Ways()

    @Test
    fun `an answer over the cable's network counts for Wi-Fi while the PC is heard there too`() {
        assertFalse(ways.mayUse(Mode.WIFI, isOnCable = true, nowMs = 0))
        ways.heard(isOnCable = true, nowMs = 0)
        assertFalse(ways.mayUse(Mode.WIFI, isOnCable = true, nowMs = 0))
        ways.heard(isOnCable = false, nowMs = 100)
        assertTrue(ways.mayUse(Mode.WIFI, isOnCable = true, nowMs = 100))
        assertTrue(ways.mayUse(Mode.WIFI, isOnCable = true, nowMs = 1099))
        assertFalse(ways.mayUse(Mode.WIFI, isOnCable = true, nowMs = 1100)) // Only on the cable by now.
    }

    @Test
    fun `the same the other way round for tethering`() {
        assertFalse(ways.mayUse(Mode.TETHERING, isOnCable = false, nowMs = 0))
        ways.heard(isOnCable = true, nowMs = 0)
        assertTrue(ways.mayUse(Mode.TETHERING, isOnCable = false, nowMs = 0))
    }

    @Test
    fun `the way that the user chose always counts, and other modes use none`() {
        assertTrue(ways.mayUse(Mode.WIFI, isOnCable = false, nowMs = 0))
        assertTrue(ways.mayUse(Mode.TETHERING, isOnCable = true, nowMs = 0))
        for (isOnCable in listOf(true, false)) {
            assertTrue(ways.mayUse(Mode.AUTOMATIC, isOnCable, nowMs = 0))
            ways.heard(isOnCable, nowMs = 0)
        }
        for (mode in listOf(Mode.WINUSB, Mode.MIDI, Mode.BLUETOOTH, Mode.PLAIN)) assertFalse(ways.mayUse(mode, isOnCable = true, nowMs = 0))
    }
}
