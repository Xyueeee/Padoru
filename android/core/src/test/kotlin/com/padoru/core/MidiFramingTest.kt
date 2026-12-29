package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** The example is also in the PC app's WiredTests.cs. If it changes here, change it there. */
class MidiFramingTest {
    private val report = "01010008ff7f00000000000000ff"
    private val wrapped = "f07d10010100087f7f00400000000000007ff7".hexToBytes()
    private val framing = MidiFraming()

    private fun read(data: ByteArray, offset: Int = 0, count: Int = data.size - offset) =
        mutableListOf<ByteArray>().also { framing.read(data, offset, count, it::add) }

    @Test fun `wraps a report`() = assertEquals(wrapped.toHex(), MidiFraming.wrap(report.hexToBytes()).toHex())

    @Test fun `puts pieces together`() {
        assertEquals(0, read(wrapped, 0, 5).size)
        assertEquals(report, read(wrapped, 5).single().toHex())
    }

    @Test fun `any bytes survive, and only the ends use the top bit`() {
        val all = ByteArray(200) { (it + 56).toByte() }
        val sent = MidiFraming.wrap(all)
        assertEquals(2, sent.count { it < 0 })
        assertEquals(all.toHex(), read(sent).single().toHex())
    }

    @Test fun `a cut off or foreign message doesn't spoil the next`() {
        val foreign = byteArrayOf(0xF0.toByte(), 0x41, 1, 0xF7.toByte())
        assertEquals(1, read("f07d00".hexToBytes() + foreign + byteArrayOf(0x90.toByte(), 1, 2) + wrapped).size)
    }
}
