package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PcListTest {
    private fun merge(wifi: List<String>, bluetooth: List<String>) =
        PcList.merge(wifi.map { it to "w" }, bluetooth.map { it to "b" }).map { "${it.name} ${it.wifi.orEmpty()}${it.bluetooth.orEmpty()}" }

    @Test fun `shows a PC once`() {
        assertEquals(listOf("LAPTOP-1 wb"), merge(listOf("LAPTOP-1"), listOf("LAPTOP-1")))
        assertEquals(listOf("Laptop-1 wb"), merge(listOf("LAPTOP-1"), listOf("Laptop-1")))
    }

    @Test fun `also if Windows cut its name`() {
        assertEquals(listOf("my-gaming-computer wb"), merge(listOf("MY-GAMING-COMPU"), listOf("my-gaming-computer")))
        assertEquals(listOf("PC w", "pc-of-someone b"), merge(listOf("PC"), listOf("pc-of-someone")))
    }

    @Test fun `keeps others apart`() {
        assertEquals(listOf("A w", "B b"), merge(listOf("A"), listOf("B")))
        assertEquals(listOf("A w", "A w", "A b"), merge(listOf("A", "A"), listOf("A")))
        assertEquals(listOf("A w", "A b", "A b"), merge(listOf("A"), listOf("A", "A")))
    }

    @Test fun `only one PC is in charge`() {
        for (mode in listOf(Mode.AUTOMATIC, Mode.WINUSB, Mode.MIDI, Mode.TETHERING)) assertEquals("cable", PcList.inCharge(mode, "cable", "picked"))
        for (mode in listOf(Mode.WIFI, Mode.BLUETOOTH, Mode.PLAIN)) assertEquals("picked", PcList.inCharge(mode, "cable", "picked"))
        for (mode in Mode.entries) {
            assertEquals("cable", PcList.inCharge(mode, "cable", null))
            assertEquals("picked", PcList.inCharge(mode, null, "picked"))
            assertEquals(null, PcList.inCharge(mode, null, null))
        }
    }
}
