package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rules are also in the PC app's ModeSyncTests.cs, from the other side. */
class ModeSyncTest {
    private var saved: Pair<Mode, Boolean>? = null
    private var adopted = 0

    private fun phone(mode: Mode, isNew: Boolean) = ModeSync(mode, isNew) { m, n -> saved = m to n }.apply { onAdopted = { adopted++ } }

    private fun ModeSync.hear(mode: Mode, isNew: Boolean) = hear(ModeSync.State(mode, isNew, false))

    @Test fun `takes over what was just chosen on the PC`() {
        val phone = phone(Mode.AUTOMATIC, false)
        phone.hear(Mode.MIDI, isNew = true)
        assertEquals(Mode.MIDI to false, phone.mode to phone.isNew)
        assertEquals(Mode.MIDI to false, saved)
        assertEquals(1, adopted)
    }

    @Test fun `keeps its own if the PC's is old`() {
        val phone = phone(Mode.WIFI, false)
        phone.hear(Mode.MIDI, isNew = false)
        assertEquals(Mode.WIFI, phone.mode)
    }

    @Test fun `goes first if both were changed`() {
        val phone = phone(Mode.AUTOMATIC, false)
        phone.pick(Mode.WIFI)
        phone.hear(Mode.MIDI, isNew = true)
        assertEquals(Mode.WIFI to true, phone.mode to phone.isNew)
        assertEquals(0, adopted)
    }

    @Test fun `a choice stays new until the PC has it`() {
        val phone = phone(Mode.AUTOMATIC, false)
        phone.pick(Mode.WIFI)
        assertEquals(Mode.WIFI to true, saved)
        phone.hear(Mode.AUTOMATIC, isNew = false)
        assertEquals(true, phone.isNew)
        phone.hear(Mode.WIFI, isNew = false)
        assertEquals(Mode.WIFI to false, saved)
    }

    @Test fun `hears the PC over Bluetooth`() {
        assertEquals(Mode.MIDI, ModeSync.decode(0x12)?.mode)
        for (byte in listOf(0, 1, 0x17, -1)) assertNull(ModeSync.decode(byte.toByte()))
    }

    /** Also in the PC app's ModeSyncTests.cs. */
    @Test fun `answers in the bits that no button uses`() {
        val held = GamepadState(buttons = setOf(Button.A, Button.B, Button.X))
        assertEquals("ff7f", HidGamepad.encodeForPcApp(GamepadState(buttons = Button.entries.toSet()), Mode.PLAIN, true).toHex().take(4))
        assertEquals("0778", HidGamepad.encodeForPcApp(held, Mode.PLAIN, true).toHex().take(4))
        assertEquals(HidGamepad.encode(held).drop(2), HidGamepad.encodeForPcApp(held, Mode.PLAIN, true).drop(2))
    }

    @Test fun `understands only valid states`() {
        assertEquals(ModeSync.State(Mode.TETHERING, true, true), ModeSync.decode(byteArrayOf(3, 1, 2)))
        assertEquals(ModeSync.State(Mode.WIFI, false, false, isReplaced = true), ModeSync.decode(byteArrayOf(4, 0, 3)))
        assertNull(ModeSync.decode(ModeSync.BLUETOOTH_REPLACED))
        assertEquals("060100", phone(Mode.PLAIN, true).encode().toHex())
        assertNull(ModeSync.decode(byteArrayOf(7, 0, 0)))
        assertNull(ModeSync.decode(byteArrayOf(-1, 0, 0)))
        assertNull(ModeSync.decode(byteArrayOf(1, 0)))
    }
}
