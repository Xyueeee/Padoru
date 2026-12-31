package com.padoru.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class HidGamepadTest {
    private fun report(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun `idle report is centred with the hat released`() {
        assertArrayEquals(report(0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), HidGamepad.encode(GamepadState()))
    }

    @Test fun `buttons use one bit each across two bytes`() {
        val r = HidGamepad.encode(GamepadState(buttons = setOf(Button.A, Button.START, Button.LS, Button.GUIDE)))
        assertEquals(0b1000_0001, r[0].toInt() and 0xff)
        assertEquals(0b0000_0101, r[1].toInt() and 0xff)
    }

    @Test fun `dpad directions are clockwise from up`() {
        assertEquals(0, HidGamepad.encode(GamepadState(dpad = Dpad.UP))[2].toInt())
        assertEquals(2, HidGamepad.encode(GamepadState(dpad = Dpad.RIGHT))[2].toInt())
        assertEquals(7, HidGamepad.encode(GamepadState(dpad = Dpad.UP_LEFT))[2].toInt())
    }

    @Test fun `sticks are signed 16 bit little endian`() {
        val r = HidGamepad.encode(GamepadState(leftX = 1f, leftY = -1f, rightX = 0.5f, rightY = 0f))
        assertArrayEquals(report(0xff, 0x7f, 0x01, 0x80, 0x00, 0x40, 0, 0), r.copyOfRange(3, 11))
    }

    @Test fun `triggers span a whole byte`() {
        val r = HidGamepad.encode(GamepadState(leftTrigger = 1f, rightTrigger = 0.5f))
        assertEquals(255, r[11].toInt() and 0xff)
        assertEquals(128, r[12].toInt() and 0xff)
    }

    @Test fun `out of range values are clamped`() {
        assertArrayEquals(
            HidGamepad.encode(GamepadState(leftX = 1f, leftTrigger = 1f)),
            HidGamepad.encode(GamepadState(leftX = 3f, leftTrigger = 9f)),
        )
    }

    /** Walks the descriptor the way a host does, to catch it drifting from the encoder. */
    @Test fun `descriptor describes exactly the reports we send`() {
        val d = HidGamepad.descriptor.map { it.toInt() and 0xff }
        var i = 0; var size = 0; var count = 0; var depth = 0; var id = -1
        val input = mutableMapOf<Int, Int>()
        val output = mutableMapOf<Int, Int>()
        val usages = mutableListOf<Int>()
        while (i < d.size) {
            val prefix = d[i]
            val length = if (prefix and 3 == 3) 4 else prefix and 3
            val value = (0 until length).sumOf { d[i + 1 + it] shl (8 * it) }
            when (prefix and 0xfc) {
                0x74 -> size = value
                0x94 -> count = value
                0x84 -> id = value
                0x80 -> input.merge(id, size * count, Int::plus)
                0x90 -> output.merge(id, size * count, Int::plus)
                0x08 -> usages += value
                0xa0 -> depth++
                0xc0 -> depth--
            }
            i += 1 + length
        }
        assertEquals(d.size, i)
        assertEquals(0, depth)
        val bits = HidGamepad.encode(GamepadState()).size * 8
        assertEquals(mapOf(HidGamepad.REPORT_ID to bits, HidGamepad.PC_APP_REPORT_ID to bits), input)
        assertEquals(mapOf(HidGamepad.PC_APP_REPORT_ID to 8), output)
        // Gamepad, hat, X, Y, Z, Rz (sticks), Rx, Ry (triggers), then the private channel's
        assertEquals(listOf(0x05, 0x39, 0x30, 0x31, 0x32, 0x35, 0x33, 0x34, 1, 2, 3), usages)
    }

    @Test
    fun `a report can say that the phone may be leaving, which changes nothing else`() {
        val held = GamepadState(buttons = setOf(Button.A), dpad = Dpad.LEFT)
        val usual = HidGamepad.encodeForPcApp(held, Mode.BLUETOOTH, isNew = false)
        val last = HidGamepad.encodeForPcApp(held, Mode.BLUETOOTH, isNew = false, mayLeave = true)
        assertEquals(usual[2].toInt() or 0x10, last[2].toInt())
        assertEquals(usual.toList().filterIndexed { at, _ -> at != 2 }, last.toList().filterIndexed { at, _ -> at != 2 })
    }
}
