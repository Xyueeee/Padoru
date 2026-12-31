package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MissingTest {
    private fun missing(isPcAppMissing: Boolean, isAdminMissing: Boolean) =
        Mode.entries.associateWith { missingFor(it, isPcAppMissing, isAdminMissing) }.filterValues { it != null }

    @Test fun `nothing is missing if the PC app is there as administrator`() = assertEquals(emptyMap<Mode, Missing>(), missing(false, false))

    @Test fun `without the PC app only DirectInput and Automatic are left`() {
        val all = listOf(Mode.WINUSB, Mode.MIDI, Mode.TETHERING, Mode.WIFI, Mode.BLUETOOTH).associateWith { Missing.PC_APP }
        assertEquals(all, missing(true, false))
        assertEquals("the app comes first, as its rights don't matter then", all, missing(true, true))
    }

    @Test fun `only WinUSB needs an administrator`() = assertEquals(mapOf(Mode.WINUSB to Missing.ADMIN), missing(false, true))

    @Test fun `the PC app is only missing after a while without a sign of it`() {
        val watch = PcAppWatch()
        assertFalse(watch.isMissing(false, 1000))
        assertFalse(watch.isMissing(false, 3999))
        assertTrue(watch.isMissing(false, 4000))
        assertFalse("found", watch.isMissing(true, 4500))
        assertFalse("a short silence", watch.isMissing(false, 5000))
        assertTrue(watch.isMissing(false, 8000))
    }

    @Test fun `it gets the same time again after a new start`() {
        val watch = PcAppWatch()
        watch.isMissing(false, 0)
        assertTrue(watch.isMissing(false, 5000))
        watch.reset()
        assertFalse(watch.isMissing(false, 6000))
        assertTrue(watch.isMissing(false, 9000))
    }
}
