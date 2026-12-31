package com.padoru.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComingBackTest {
    @Test fun `pairs at once if Wi-Fi was used or is wanted`() {
        for (left in listOf(Mode.WIFI, Mode.TETHERING)) assertTrue(ComingBack.shouldPair(Mode.AUTOMATIC, left, isStillAway = true, sinceMs = 0))
        assertTrue(ComingBack.shouldPair(Mode.WIFI, Mode.BLUETOOTH, isStillAway = true, sinceMs = 0))
        assertTrue(ComingBack.shouldPair(Mode.TETHERING, Mode.WINUSB, isStillAway = true, sinceMs = 0))
    }

    @Test fun `also if the PC took it back over Bluetooth meanwhile, as Wi-Fi would be gone for good otherwise`() =
        assertTrue(ComingBack.shouldPair(Mode.AUTOMATIC, Mode.WIFI, isStillAway = false, sinceMs = 0))

    @Test fun `gives the cable a moment first, as it can say it by itself`() {
        for (mode in listOf(Mode.WINUSB, Mode.MIDI, Mode.AUTOMATIC)) {
            assertFalse(ComingBack.shouldPair(mode, Mode.WINUSB, isStillAway = true, sinceMs = 4900))
            assertTrue(ComingBack.shouldPair(mode, Mode.WINUSB, isStillAway = true, sinceMs = 5000))
            assertFalse(ComingBack.shouldPair(mode, Mode.WINUSB, isStillAway = false, sinceMs = 9000))
        }
    }

    @Test fun `adding it on the PC takes it back, without a tap here`() {
        assertTrue(ComingBack.isTakenBack(ModeSync.State(Mode.WINUSB, isNew = false, isCableAllowed = false)))
        assertTrue(ComingBack.isTakenBack(ModeSync.State(Mode.PLAIN, isNew = true, isCableAllowed = false)))
    }

    @Test fun `but not while the PC only asks who this is, or sends it away`() {
        assertFalse(ComingBack.isTakenBack(ModeSync.State(Mode.PLAIN, isNew = false, isCableAllowed = false)))
        assertFalse(ComingBack.isTakenBack(ModeSync.State(Mode.WINUSB, isNew = false, isCableAllowed = false, isReplaced = true, isRemoved = true)))
    }

    @Test fun `never for Bluetooth, which comes back without it`() {
        for (mode in listOf(Mode.BLUETOOTH, Mode.PLAIN)) assertFalse(ComingBack.shouldPair(mode, Mode.WIFI, isStillAway = true, sinceMs = 9000))
    }
}
