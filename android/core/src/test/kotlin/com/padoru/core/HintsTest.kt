package com.padoru.core

import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionStatus.Bluetooth
import com.padoru.core.ConnectionStatus.Wifi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HintsTest {
    /** Automatic tries Bluetooth, as nothing was found over Wi-Fi. */
    private val trying = ConnectionStatus(Mode.AUTOMATIC, Connection.BLUETOOTH, wifi = Wifi.SEARCHING, isBluetoothSetUp = true)

    private fun hints(status: ConnectionStatus, isPcAppMissing: Boolean = true, hasNetwork: Boolean = true, canUseWifi: Boolean = false, isUnanswered: Boolean = false, waitedMs: Long = 60_000) =
        hintsFor(status, isPcAppMissing, hasNetwork, canUseWifi, isUnanswered, waitedMs)

    @Test fun `says that Padoru isn't open on the PC`() = assertEquals(listOf(Hint.PC_APP, Hint.SAME_NETWORK), hints(trying))

    @Test fun `nothing to say while it's still looking`() = assertEquals(emptyList<Hint>(), hints(trying, waitedMs = 9_000))

    @Test fun `nothing to say once something works`() =
        assertEquals(emptyList<Hint>(), hints(trying.copy(isWorking = true, inUse = Mode.BLUETOOTH), hasNetwork = false))

    @Test fun `without a network it says that too`() = assertEquals(listOf(Hint.PC_APP, Hint.NETWORK), hints(trying, hasNetwork = false))

    @Test fun `Bluetooth only matters if it was set up`() {
        val off = trying.copy(chosen = Connection.WIFI, bluetooth = Bluetooth.OFF)
        assertEquals(listOf(Hint.PC_APP, Hint.SAME_NETWORK, Hint.BLUETOOTH_OFF), hints(off))
        assertEquals(listOf(Hint.PC_APP, Hint.SAME_NETWORK), hints(off.copy(isBluetoothSetUp = false)))
        assertEquals(listOf(Hint.PC_APP, Hint.SAME_NETWORK, Hint.PERMISSION), hints(off.copy(bluetooth = Bluetooth.NO_PERMISSION)))
    }

    @Test fun `what the words already say isn't said twice`() {
        val off = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, isBluetoothSetUp = true, bluetooth = Bluetooth.OFF)
        assertEquals(Words.BLUETOOTH_OFF, lights(off).words)
        assertEquals(listOf(Hint.PC_APP), hints(off))
    }

    @Test fun `a cable that doesn't work has to be set up once`() {
        val plugged = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, wifi = Wifi.SEARCHING, isOverdue = true)
        assertEquals(listOf(Hint.CABLE), hints(plugged, isPcAppMissing = false))
        assertEquals("without the PC app no cable works", listOf(Hint.PC_APP, Hint.SAME_NETWORK), hints(plugged))
        assertEquals("it's there", emptyList<Hint>(), hints(plugged.copy(cable = Mode.MIDI), isPcAppMissing = false))
    }

    @Test fun `a cable may only charge while Bluetooth is tried`() =
        assertEquals(listOf(Hint.BLUETOOTH_PC), hints(trying.copy(isOverdue = true), isPcAppMissing = false))

    @Test fun `a PC that is only known over Bluetooth can be chosen for Wi-Fi too`() {
        val only = trying.copy(wifi = Wifi.NONE)
        assertEquals(listOf(Hint.PAIR, Hint.BLUETOOTH_PC), hints(only.copy(isOverdue = true), isPcAppMissing = false, canUseWifi = true))
        assertEquals("not seen there", listOf(Hint.BLUETOOTH_PC), hints(only, isPcAppMissing = false))
        assertEquals("already chosen", listOf(Hint.BLUETOOTH_PC), hints(trying, isPcAppMissing = false, canUseWifi = true))
        assertEquals("it works", emptyList<Hint>(), hints(only.copy(isWorking = true, inUse = Mode.BLUETOOTH), isPcAppMissing = false, canUseWifi = true))
    }

    @Test fun `the PC doesn't know this phone any more`() =
        assertEquals(listOf(Hint.PAIR), hints(trying.copy(wifi = Wifi.UNPAIRED), isPcAppMissing = false))

    @Test fun `a network can keep them apart`() {
        assertEquals(listOf(Hint.UNANSWERED, Hint.BLUETOOTH_PC), hints(trying, isPcAppMissing = false, isUnanswered = true))
        val off = trying.copy(chosen = Connection.WIFI, bluetooth = Bluetooth.OFF)
        assertEquals("Bluetooth would still work", listOf(Hint.UNANSWERED, Hint.BLUETOOTH_OFF), hints(off, isPcAppMissing = false, isUnanswered = true))
    }

    @Test fun `a network that the user refused isn't asked about, only mentioned`() =
        assertEquals(listOf(Hint.PC_APP, Hint.REFUSED_NETWORK), hints(trying.copy(wifi = Wifi.REFUSED_NETWORK)))

    @Test fun `without Wi-Fi, a network doesn't matter to Bluetooth`() =
        assertEquals(listOf(Hint.PC_APP), hints(trying.copy(wifi = Wifi.NONE), hasNetwork = false))

    @Test fun `in every situation, what it asks is about something that could help`() {
        var count = 0
        for (chosen in Connection.entries) for (wifi in Wifi.entries) for (bluetooth in Bluetooth.entries) for (flags in 0 until 64) {
            fun has(bit: Int) = flags shr bit and 1 == 1
            val isMissing = has(0)
            val status = ConnectionStatus(Mode.AUTOMATIC, chosen, wifi = wifi, bluetooth = bluetooth, isBluetoothSetUp = has(1), isOverdue = has(2))
            // The chooser never goes there otherwise.
            if (chosen == Connection.BLUETOOTH && !status.isBluetoothSetUp || chosen == Connection.WIRED || wifi == Wifi.CONNECTED) continue
            count++
            val asked = hints(status, isMissing, hasNetwork = has(3), canUseWifi = has(4), isUnanswered = has(5))
            val about = "$status missing=$isMissing: $asked"
            if (chosen == Connection.BLUETOOTH) assertFalse(about, Hint.CABLE in asked)
            if (!isMissing) assertFalse(about, Hint.PC_APP in asked || Hint.SAME_NETWORK in asked)
            if (!status.isBluetoothSetUp) assertFalse(about, asked.any { it in setOf(Hint.BLUETOOTH_OFF, Hint.PERMISSION, Hint.BLUETOOTH_PC) })
            if (bluetooth != Bluetooth.FINE) assertFalse(about, Hint.BLUETOOTH_PC in asked)
            assertTrue(about, asked.size <= 3)
            assertEquals(about, asked.distinct(), asked)
            // Once it waited for long, trying without a word would look like it's about to work.
            val isTrying = chosen == Connection.BLUETOOTH || isMissing && wifi != Wifi.NONE
            if (isTrying && wifi != Wifi.PAIRING) assertTrue(about, asked.isNotEmpty() || lights(status).words != null)
        }
        assertTrue(count > 1000)
    }

    @Test fun `only for Automatic, and not while the PC sent this phone away`() {
        for (mode in Mode.entries - Mode.AUTOMATIC) assertEquals(emptyList<Hint>(), hints(trying.copy(mode = mode)))
        assertEquals(emptyList<Hint>(), hints(trying.copy(leave = ModeSync.Leave.REMOVED, left = Mode.WIFI)))
        assertEquals(emptyList<Hint>(), hints(trying.copy(wifi = Wifi.PAIRING, chosen = Connection.WIFI)))
    }

    @Test fun `what only a tap can solve gets one, also with Automatic on`() {
        assertEquals(Words.UNPAIRED, fixFor(listOf(Hint.PAIR, Hint.BLUETOOTH_PC), isInMenu = false))
        assertEquals(Words.PERMISSION, fixFor(listOf(Hint.PC_APP, Hint.PERMISSION), isInMenu = true))
        assertEquals("the menu says the likelier cause first", null, fixFor(listOf(Hint.PC_APP, Hint.PERMISSION), isInMenu = false))
        assertEquals("only questions", null, fixFor(listOf(Hint.PC_APP, Hint.SAME_NETWORK, Hint.BLUETOOTH_OFF), isInMenu = true))
        assertEquals(null, fixFor(emptyList(), isInMenu = true))
    }

    @Test fun `without a PC, choosing one is all it says`() {
        val none = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, isOverdue = true)
        assertEquals(listOf(Hint.NO_PC), hints(none))
        assertEquals(listOf(Hint.NO_PC), hints(none, isPcAppMissing = false))
        assertEquals("it can't be found without a network", listOf(Hint.NO_PC, Hint.NETWORK), hints(none, hasNetwork = false))
        assertEquals("the cable may still start", emptyList<Hint>(), hints(none, waitedMs = 2_000))
        assertEquals("the cable works without choosing one", emptyList<Hint>(), hints(none.copy(isWorking = true, inUse = Mode.WINUSB)))
    }
}
