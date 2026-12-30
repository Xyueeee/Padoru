package com.padoru.core

import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionChooser.Connection.BLUETOOTH
import com.padoru.core.ConnectionChooser.Connection.WIFI
import com.padoru.core.ConnectionChooser.Connection.WIRED
import org.junit.Assert.assertEquals
import org.junit.Test

class HandoverTest {
    private val handover = Handover()

    private fun check(expected: Connection?, isNewWorking: Boolean, vararg working: Connection, nowMs: Long, mode: Mode = Mode.WIFI, mayUseBluetooth: Boolean = false) =
        assertEquals(expected, handover.update(mode, isNewWorking, working.toSet(), nowMs, mayUseBluetooth))

    @Test fun `nothing is kept if nothing changed`() {
        check(null, false, WIFI, nowMs = 0)
        check(null, true, WIFI, BLUETOOTH, nowMs = 100)
    }

    @Test fun `the old one stays until the new one is steady`() {
        handover.start(BLUETOOTH)
        check(BLUETOOTH, false, BLUETOOTH, nowMs = 0)
        check(BLUETOOTH, false, BLUETOOTH, nowMs = 600_000)
        check(BLUETOOTH, true, BLUETOOTH, WIFI, nowMs = 600_100)
        check(BLUETOOTH, true, BLUETOOTH, WIFI, nowMs = 602_099)
        check(null, true, BLUETOOTH, WIFI, nowMs = 602_100)
        check(null, false, BLUETOOTH, nowMs = 602_200)
    }

    @Test fun `a new one that drops out starts over`() {
        handover.start(BLUETOOTH)
        check(BLUETOOTH, true, BLUETOOTH, WIFI, nowMs = 0)
        check(BLUETOOTH, false, BLUETOOTH, nowMs = 1_000)
        check(BLUETOOTH, true, BLUETOOTH, WIFI, nowMs = 1_500)
        check(BLUETOOTH, true, BLUETOOTH, WIFI, nowMs = 3_000)
        check(null, true, BLUETOOTH, WIFI, nowMs = 3_500)
    }

    /** The cable can only be used in one way at a time, so the old one ends before the new one can start. */
    @Test fun `Wi-Fi helps out while the cable changes`() {
        handover.start(WIRED)
        check(WIRED, false, WIRED, WIFI, nowMs = 0, mode = Mode.MIDI)
        check(WIFI, false, WIFI, nowMs = 500, mode = Mode.MIDI)
        check(WIFI, false, WIFI, nowMs = 300_000, mode = Mode.MIDI)
        check(WIFI, true, WIFI, WIRED, nowMs = 300_500, mode = Mode.MIDI)
        check(null, true, WIFI, WIRED, nowMs = 302_500, mode = Mode.MIDI)
    }

    /** The PC says so before it lets go of the cable, and waits for this. */
    @Test fun `Bluetooth gets ready while the cable still works`() {
        handover.leave(WIRED)
        check(WIRED, true, WIRED, nowMs = 0, mode = Mode.WINUSB, mayUseBluetooth = true)
        assertEquals(BLUETOOTH, handover.helper)
        check(WIRED, true, WIRED, BLUETOOTH, nowMs = 3_000, mode = Mode.WINUSB, mayUseBluetooth = true)
        assertEquals(BLUETOOTH, handover.helper)
        check(BLUETOOTH, false, BLUETOOTH, nowMs = 3_500, mode = Mode.WINUSB, mayUseBluetooth = true)
        assertEquals(null, handover.helper)
        check(BLUETOOTH, false, BLUETOOTH, WIRED, nowMs = 9_000, mode = Mode.TETHERING, mayUseBluetooth = true)
        check(BLUETOOTH, true, BLUETOOTH, WIFI, nowMs = 60_000, mode = Mode.TETHERING, mayUseBluetooth = true)
        check(null, true, BLUETOOTH, WIFI, nowMs = 62_000, mode = Mode.TETHERING, mayUseBluetooth = true)
    }

    @Test fun `Wi-Fi goes first if it's there, and Bluetooth is only used if it may`() {
        handover.leave(WIRED)
        check(WIRED, true, WIRED, WIFI, nowMs = 0, mode = Mode.WINUSB, mayUseBluetooth = true)
        assertEquals(WIFI, handover.helper)
        check(WIRED, true, WIRED, nowMs = 100, mode = Mode.WINUSB)
        assertEquals(null, handover.helper)
    }

    @Test fun `choosing the cable's next mode doesn't start over`() {
        handover.leave(WIRED)
        check(WIRED, true, WIRED, nowMs = 0, mode = Mode.WINUSB, mayUseBluetooth = true)
        handover.start(WIRED)
        check(WIRED, false, WIRED, nowMs = 100, mode = Mode.MIDI, mayUseBluetooth = true)
        assertEquals(BLUETOOTH, handover.helper)
    }

    @Test fun `a PC that stays on the cable after all ends it`() {
        handover.leave(WIRED)
        check(WIRED, true, WIRED, nowMs = 0, mode = Mode.WINUSB, mayUseBluetooth = true)
        check(WIRED, true, WIRED, nowMs = 10_000, mode = Mode.WINUSB, mayUseBluetooth = true)
        assertEquals(null, handover.helper)
        check(null, true, WIRED, nowMs = 12_000, mode = Mode.WINUSB, mayUseBluetooth = true)
    }

    /** The PC takes the cable once this helps out. It can't say so before, or the phone would think it has to change its USB mode. */
    @Test fun `Bluetooth gets ready while the cable isn't in the chosen mode yet`() {
        handover.start(WIRED)
        check(WIRED, false, WIRED, nowMs = 0, mode = Mode.WINUSB, mayUseBluetooth = true)
        assertEquals(BLUETOOTH, handover.helper)
        check(BLUETOOTH, false, BLUETOOTH, nowMs = 2_000, mode = Mode.WINUSB, mayUseBluetooth = true)
        assertEquals(null, handover.helper)
        check(BLUETOOTH, true, BLUETOOTH, WIRED, nowMs = 5_000, mode = Mode.WINUSB, mayUseBluetooth = true)
        check(null, true, BLUETOOTH, WIRED, nowMs = 7_000, mode = Mode.WINUSB, mayUseBluetooth = true)
    }

    @Test fun `without a cable mode, nothing else has to help`() {
        handover.start(WIRED)
        check(WIRED, false, WIRED, nowMs = 0, mode = Mode.WIFI, mayUseBluetooth = true)
        assertEquals(null, handover.helper)
    }

    @Test fun `the cable in its next mode helps out if nothing else can`() {
        handover.leave(WIRED)
        check(WIRED, false, WIRED, nowMs = 0, mode = Mode.TETHERING)
        check(WIRED, false, nowMs = 500, mode = Mode.TETHERING)
        check(WIRED, false, WIRED, nowMs = 3_000, mode = Mode.TETHERING)
    }

    @Test fun `an old one that's gone can come back, but isn't waited for forever`() {
        handover.start(BLUETOOTH)
        check(BLUETOOTH, false, nowMs = 0)
        check(BLUETOOTH, false, nowMs = 59_999)
        check(BLUETOOTH, false, BLUETOOTH, nowMs = 60_000)
        check(BLUETOOTH, false, nowMs = 61_000)
        check(null, false, nowMs = 121_000)
        check(null, false, BLUETOOTH, nowMs = 121_100)
    }

    /** Games see that one by itself, so they'd get everything twice. */
    @Test fun `a plain controller takes over at once`() {
        handover.start(WIFI)
        check(WIFI, false, WIFI, nowMs = 0, mode = Mode.PLAIN)
        check(null, true, WIFI, BLUETOOTH, nowMs = 100, mode = Mode.PLAIN)
    }

    @Test fun `can be given up`() {
        handover.start(WIFI)
        handover.stop()
        check(null, false, WIFI, nowMs = 0)
    }
}
