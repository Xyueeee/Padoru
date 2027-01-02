package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun `a PC that got a new id shows once`() {
        // Such as after Windows was installed again. "!" is there now, "*" is the one that the user picked.
        fun shown(vararg pcs: String) = PcList.withoutOld(pcs.toList(), { it.trimEnd('!', '*').dropLast(1) }, { '!' in it }, { '*' in it })
        assertEquals(listOf("PC2!"), shown("PC1", "PC2!"))
        assertEquals("even if the old one is picked", listOf("PC2!"), shown("PC1*", "PC2!"))
        assertEquals("neither is there", listOf("PC2*"), shown("PC1", "PC2*"))
        assertEquals("large and small letters", listOf("pc2!"), shown("PC1", "pc2!"))
        assertEquals("both are there, so they're two", listOf("PC1!", "PC2!*"), shown("PC1!", "PC2!*"))
        assertEquals("other names", listOf("A1", "B1!", "C1*"), shown("A1", "B1!", "C1*"))
        assertEquals("nothing tells which one", listOf("PC1", "PC2"), shown("PC1", "PC2"))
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

    @Test fun `unpairing a PC also lets go of it over Bluetooth`() {
        assertTrue(PcList.isUnpairedToo("DESKTOP-ABC", isPicked = true, bluetoothName = "DESKTOP-ABC"))
        assertTrue("cut by Windows", PcList.isUnpairedToo("A-VERY-LONG-NAM", isPicked = false, bluetoothName = "A-VERY-LONG-NAME-PC"))
        assertFalse("another PC", PcList.isUnpairedToo("DESKTOP-ABC", isPicked = true, bluetoothName = "LAPTOP"))
        assertTrue("Bluetooth is off, so only the choice tells", PcList.isUnpairedToo("DESKTOP-ABC", isPicked = true, bluetoothName = null))
        assertFalse(PcList.isUnpairedToo("DESKTOP-ABC", isPicked = false, bluetoothName = null))
        assertTrue("its name was never known", PcList.isUnpairedToo("", isPicked = true, bluetoothName = "DESKTOP-ABC"))
    }

    @Test fun `choosing a PC that only has Bluetooth means to use that`() {
        assertFalse(PcList.isGuess(Mode.AUTOMATIC, hasWifi = false))
        assertTrue("Wi-Fi goes first", PcList.isGuess(Mode.AUTOMATIC, hasWifi = true))
        // As before in every other mode.
        for (mode in Mode.entries - Mode.AUTOMATIC) for (hasWifi in listOf(true, false)) assertEquals("$mode", !mode.isBluetooth, PcList.isGuess(mode, hasWifi))
    }
}
