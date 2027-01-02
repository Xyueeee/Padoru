package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rules are also in the PC app's ModeSyncTests.cs, from the other side. */
class ModeSyncTest {
    private var saved: Pair<Mode, Boolean>? = null
    private var adopted = 0
    private var savedMoves: ModeSync.Moves? = null

    private fun phone(mode: Mode, isNew: Boolean) = ModeSync(mode, isNew) { m, n -> saved = m to n }.apply { onAdopted = { adopted++ } }

    private fun ModeSync.hear(mode: Mode, isNew: Boolean) = hear(ModeSync.State(mode, isNew, false))

    @Test fun `learns from the PC which way it may switch by itself`() {
        val phone = phone(Mode.AUTOMATIC, false).apply { saveMoves = { savedMoves = it } }
        assertEquals(ModeSync.Moves(true, true), phone.moves)
        phone.hear(ModeSync.decode(byteArrayOf(0, 0x10, 2))!!)
        assertEquals(ModeSync.Moves(false, true), phone.moves)
        assertEquals(phone.moves, savedMoves)
        phone.hear(ModeSync.decode(byteArrayOf(0, 1, 2))!!)
        assertEquals("a new mode doesn't say it", ModeSync.Moves(false, true), phone.moves)
        phone.hear(ModeSync.decode(byteArrayOf(0, 2, 3))!!)
        assertEquals("nor does having to leave", ModeSync.Moves(false, true), phone.moves)
        phone.hear(ModeSync.decode(byteArrayOf(0, 0x20, 2))!!)
        assertEquals(ModeSync.Moves(true, false), phone.moves)
        phone.hear(ModeSync.decode(byteArrayOf(0, 0, 2))!!)
        assertEquals("older versions of the PC app allow both", ModeSync.Moves(true, true), phone.moves)
    }

    @Test fun `stays away once removed on the PC, until the user wants back`() {
        assertEquals(ModeSync.Leave.REMOVED, ModeSync.decode(byteArrayOf(0, 4, 3))!!.leave)
        assertEquals(ModeSync.Leave.FULL, ModeSync.decode(byteArrayOf(0, 2, 3))!!.leave)
        assertNull(ModeSync.decode(byteArrayOf(0, 0, 2))!!.leave)
        val phone = phone(Mode.AUTOMATIC, false)
        assertEquals(0x22, phone.kind.toInt())
        phone.wantsBack = true
        assertEquals(0x32, phone.encode().last().toInt())
        phone.hear(ModeSync.decode(byteArrayOf(6, 0, 0))!!)
        assertEquals("the PC only asks who this is", true, phone.wantsBack)
        phone.hear(ModeSync.decode(byteArrayOf(0, 0, 0))!!)
        assertEquals("the PC took it back", false, phone.wantsBack)
    }

    @Test fun `remembers that the PC removed it, until the PC takes it back`() {
        val saved = mutableListOf<Mode?>()
        val phone = phone(Mode.AUTOMATIC, false)
        phone.saveRemoved = { saved += it }
        phone.removedFrom = Mode.WINUSB
        phone.hear(ModeSync.decode(byteArrayOf(6, 0, 0))!!)
        assertEquals("the PC only asks who this is", Mode.WINUSB, phone.removedFrom)
        phone.wantsBack = true
        phone.takenBack()
        assertEquals(null, phone.removedFrom)
        assertEquals(false, phone.wantsBack)
        phone.removedFrom = Mode.WIFI
        phone.hear(ModeSync.decode(byteArrayOf(0, 0, 0))!!)
        phone.hear(ModeSync.decode(byteArrayOf(0, 0, 0))!!)
        assertEquals("only saved when it changes", listOf(Mode.WINUSB, null, Mode.WIFI, null), saved)
    }

    @Test fun `hears that over Bluetooth too`() {
        assertEquals(ModeSync.Moves(true, true), ModeSync.movesOf(0x40))
        assertEquals(ModeSync.Moves(false, true), ModeSync.movesOf(0x41))
        assertEquals(ModeSync.Moves(true, false), ModeSync.movesOf(0x42))
        assertEquals(ModeSync.Moves(false, false), ModeSync.movesOf(0x43))
        for (other in listOf<Byte>(0, 1, 0x10, 0x20, 0x30, 0x3f, 0x44, -1)) assertNull(ModeSync.movesOf(other))
    }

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
        assertEquals("ffff", HidGamepad.encodeForPcApp(GamepadState(buttons = Button.entries.toSet()), Mode.PLAIN, true).toHex().take(4))
        assertEquals("07f8", HidGamepad.encodeForPcApp(held, Mode.PLAIN, true).toHex().take(4))
        assertEquals(HidGamepad.encode(held).drop(2), HidGamepad.encodeForPcApp(held, Mode.PLAIN, true).drop(2))
    }

    /** Also in the PC app's ModeSyncTests.cs. */
    @Test fun `says who it is over Bluetooth`() {
        val report = HidGamepad.identity("0a1b2c3d4e5f6072", kind = 1, times = byteArrayOf(0x34, 0x12))
        assertEquals("34800a1b2c3d4e5f6072590112", report.toHex())
        assertEquals(HidGamepad.encode(GamepadState()).size, report.size)
        assertNull(ModeSync.decode(ModeSync.BLUETOOTH_WHO))
    }

    @Test fun `says whether it is a tablet`() {
        val phone = phone(Mode.WIFI, false)
        assertEquals("040022", phone.encode().toHex())
        phone.isTablet = { true }
        assertEquals("040021", phone.encode().toHex())
    }

    @Test fun `knows why it has to leave`() {
        assertEquals(ModeSync.State(Mode.WIFI, false, false, isReplaced = true, isFull = true), ModeSync.decode(byteArrayOf(4, 2, 3)))
        assertEquals(false, ModeSync.decode(byteArrayOf(4, 1, 3))?.isFull)
        assertNull(ModeSync.decode(ModeSync.BLUETOOTH_FULL))
    }

    @Test fun `understands only valid states`() {
        assertEquals(ModeSync.State(Mode.TETHERING, true, true), ModeSync.decode(byteArrayOf(3, 1, 2)))
        assertEquals(ModeSync.State(Mode.WIFI, false, false, isReplaced = true), ModeSync.decode(byteArrayOf(4, 0, 3)))
        assertNull(ModeSync.decode(ModeSync.BLUETOOTH_REPLACED))
        assertEquals("060122", phone(Mode.PLAIN, true).encode().toHex())
        assertNull(ModeSync.decode(byteArrayOf(7, 0, 0)))
        assertNull(ModeSync.decode(byteArrayOf(-1, 0, 0)))
        assertNull(ModeSync.decode(byteArrayOf(1, 0)))
    }
}
