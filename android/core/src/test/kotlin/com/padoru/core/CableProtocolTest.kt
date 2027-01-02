package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The input is also in the PC app's UsbPhonesTests.cs. If they change here, change it there. */
class CableProtocolTest {
    @Test fun `sends the same report as Bluetooth, id included`() {
        val state = GamepadState(buttons = setOf(Button.A), leftX = 1f, rightTrigger = 1f)
        assertEquals("01010008ff7f00000000000000ff", CableProtocol.input(state).toHex())
    }

    @Test fun `reads the PC's name from its announcement`() {
        val beacon = "5061640101111213141516171842c3bc726f".hexToBytes()
        assertEquals("B\u00fcro", CableProtocol.pc(beacon, beacon.size)?.name)
    }

    @Test fun `ignores anything else`() {
        assertNull(CableProtocol.pc(byteArrayOf(1, 2, 3), 3))
        assertNull(CableProtocol.pc(ByteArray(64), 0))
    }

    @Test fun `reads what the cable is for next`() {
        assertEquals(CableProtocol.Next.TETHERING, CableProtocol.next("506164010802".hexToBytes(), 6))
        assertNull(CableProtocol.next("506164010803".hexToBytes(), 6))
        assertNull(CableProtocol.next("5061640108".hexToBytes(), 5))
        assertNull(CableProtocol.next(CableProtocol.input(GamepadState()), 14))
    }

    @Test fun `knows when the PC leaves`() {
        assertEquals(true, CableProtocol.isLeaving("506164010a".hexToBytes(), 5))
        assertEquals(false, CableProtocol.isLeaving(CableProtocol.PING, 5))
        assertEquals(false, CableProtocol.isLeaving("506164010802".hexToBytes(), 6))
    }

    @Test fun `says and reads the mode`() {
        assertEquals("50616401090401000102030405060708", CableProtocol.mode("040100".hexToBytes(), "0102030405060708").toHex())
        assertEquals(ModeSync.State(Mode.MIDI, true, false), CableProtocol.mode("5061640109020101".hexToBytes(), 8))
        assertNull(CableProtocol.mode("5061640109070100".hexToBytes(), 8))
        assertNull(CableProtocol.mode("506164010802".hexToBytes(), 6))
    }

    @Test fun `reads the player number`() {
        assertEquals(Feedback(4, 0, 255), CableProtocol.feedback("506164010c0400ff".hexToBytes(), 8))
        assertNull(CableProtocol.feedback("5061640109020101".hexToBytes(), 8))
        assertNull(CableProtocol.mode("506164010c0400ff".hexToBytes(), 8))
    }

    @Test fun `reads and answers the question of the latency test`() {
        assertEquals(42.toByte(), CableProtocol.question("506164010d2a".hexToBytes(), 6))
        assertNull(CableProtocol.question("506164010802".hexToBytes(), 6))
        assertNull(CableProtocol.next("506164010d02".hexToBytes(), 6))
        assertEquals("506164010e2a3412", CableProtocol.answer(42, byteArrayOf(0x34, 0x12)).toHex())
    }

    @Test fun `only talks to Padoru`() {
        assertEquals(true, CableProtocol.isPc("Padoru", "Padoru PC"))
        assertEquals(false, CableProtocol.isPc("Android", "Android Auto"))
        assertEquals(false, CableProtocol.isPc(null, null))
    }
}
