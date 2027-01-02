package com.padoru.core

import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionStatus.Bluetooth
import com.padoru.core.ConnectionStatus.Wifi
import com.padoru.core.Light.ASK
import com.padoru.core.Light.BUSY
import com.padoru.core.Light.OFF
import com.padoru.core.Light.READY
import com.padoru.core.Light.USE
import org.junit.Assert.assertEquals
import org.junit.Test

class LightsTest {
    private fun check(wifi: Light, bluetooth: Light, cable: Light, kind: Mode?, words: Words?, status: ConnectionStatus) =
        assertEquals(Lights(wifi, bluetooth, cable, kind, words), lights(status))

    @Test fun `nothing is set up yet`() = check(OFF, OFF, OFF, null, null, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI))

    @Test fun `what's in use is lit, what's set up is ready`() {
        val all = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, isWorking = true, inUse = Mode.WIFI, wifi = Wifi.CONNECTED, isBluetoothSetUp = true)
        check(USE, READY, OFF, null, null, all)
        check(READY, USE, OFF, null, null, all.copy(chosen = Connection.BLUETOOTH, inUse = Mode.BLUETOOTH, wifi = Wifi.SEARCHING))
        check(READY, READY, USE, Mode.WINUSB, null, all.copy(chosen = Connection.WIRED, inUse = Mode.WINUSB, cable = Mode.WINUSB))
        check(READY, READY, USE, Mode.MIDI, null, all.copy(chosen = Connection.WIRED, inUse = Mode.MIDI, cable = Mode.MIDI))
        check(READY, READY, USE, Mode.TETHERING, null, all.copy(inUse = Mode.TETHERING, cable = Mode.TETHERING))
        check(USE, READY, READY, Mode.WINUSB, null, all.copy(mode = Mode.WIFI, cable = Mode.WINUSB))
    }

    @Test fun `DirectInput is Bluetooth too`() =
        check(OFF, USE, OFF, null, null, ConnectionStatus(Mode.PLAIN, Connection.BLUETOOTH, isWorking = true, inUse = Mode.PLAIN, isBluetoothSetUp = true))

    @Test fun `isn't ready without a network`() {
        val cable = ConnectionStatus(Mode.AUTOMATIC, Connection.WIRED, isWorking = true, inUse = Mode.WINUSB, wifi = Wifi.SEARCHING, cable = Mode.WINUSB, isOffNetwork = true)
        check(OFF, OFF, USE, Mode.WINUSB, null, cable)
        assertEquals(RowState.NOT_CONNECTED, rowStates(cable).wifi)
        check(BUSY, OFF, OFF, null, null, ConnectionStatus(Mode.WIFI, Connection.WIFI, wifi = Wifi.SEARCHING, isOffNetwork = true))
    }

    @Test fun `what was chosen blinks until it works`() {
        check(BUSY, OFF, OFF, null, null, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, wifi = Wifi.SEARCHING))
        check(BUSY, OFF, OFF, null, null, ConnectionStatus(Mode.WIFI, Connection.WIFI))
        check(OFF, BUSY, OFF, null, null, ConnectionStatus(Mode.BLUETOOTH, Connection.BLUETOOTH))
        check(OFF, BUSY, OFF, null, null, ConnectionStatus(Mode.AUTOMATIC, Connection.BLUETOOTH, isBluetoothSetUp = true))
        for (mode in listOf(Mode.WINUSB, Mode.MIDI)) check(READY, OFF, BUSY, mode, null, ConnectionStatus(mode, Connection.WIRED, wifi = Wifi.SEARCHING))
        check(READY, OFF, BUSY, Mode.TETHERING, null, ConnectionStatus(Mode.TETHERING, Connection.WIFI, wifi = Wifi.SEARCHING))
        check(READY, OFF, BUSY, null, null, ConnectionStatus(Mode.AUTOMATIC, Connection.WIRED, wifi = Wifi.CONNECTED, isWaiting = true))
    }

    @Test fun `waits for tethering although Wi-Fi works, if it may not leave the cable`() =
        check(READY, OFF, BUSY, Mode.TETHERING, null, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, wifi = Wifi.CONNECTED, isWaiting = true))

    @Test fun `the old one stays in use until the new one works`() {
        val old = ConnectionStatus(Mode.BLUETOOTH, Connection.BLUETOOTH, inUse = Mode.WIFI, wifi = Wifi.CONNECTED, isBluetoothSetUp = true)
        check(USE, BUSY, OFF, null, null, old)
        check(USE, OFF, BUSY, Mode.WINUSB, null, old.copy(mode = Mode.WINUSB, chosen = Connection.WIRED, isBluetoothSetUp = false))
        check(READY, OFF, BUSY, Mode.MIDI, null, old.copy(mode = Mode.MIDI, chosen = Connection.WIRED, inUse = Mode.WINUSB, cable = Mode.WINUSB, isBluetoothSetUp = false))
    }

    @Test fun `asks for the code and for pairing again`() {
        check(ASK, OFF, OFF, null, Words.CODE, ConnectionStatus(Mode.WIFI, Connection.WIFI, wifi = Wifi.PAIRING))
        check(ASK, USE, OFF, null, Words.CODE, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, inUse = Mode.BLUETOOTH, wifi = Wifi.PAIRING, isBluetoothSetUp = true))
        check(ASK, OFF, OFF, null, Words.UNPAIRED, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, wifi = Wifi.UNPAIRED))
        check(READY, OFF, ASK, Mode.TETHERING, Words.CODE, ConnectionStatus(Mode.TETHERING, Connection.WIFI, wifi = Wifi.PAIRING))
        check(OFF, USE, OFF, null, null, ConnectionStatus(Mode.BLUETOOTH, Connection.BLUETOOTH, isWorking = true, inUse = Mode.BLUETOOTH, wifi = Wifi.UNPAIRED, isBluetoothSetUp = true))
    }

    @Test fun `says why the PC sent this phone away, on the connection it used`() {
        val gone = ConnectionStatus(Mode.AUTOMATIC, null, wifi = Wifi.SEARCHING, isBluetoothSetUp = true)
        check(ASK, READY, OFF, null, Words.REMOVED, gone.copy(leave = ModeSync.Leave.REMOVED, left = Mode.WIFI))
        check(READY, ASK, OFF, null, Words.FULL, gone.copy(leave = ModeSync.Leave.FULL, left = Mode.BLUETOOTH))
        check(READY, READY, ASK, Mode.WINUSB, Words.REPLACED, gone.copy(leave = ModeSync.Leave.REPLACED, left = Mode.WINUSB))
    }

    private val problems = mapOf(
        Bluetooth.NO_PERMISSION to Words.PERMISSION, Bluetooth.OFF to Words.BLUETOOTH_OFF, Bluetooth.BLOCKED to Words.BLOCKED, Bluetooth.UNSUPPORTED to Words.UNSUPPORTED,
    )

    @Test fun `Bluetooth only asks if it was chosen`() {
        for ((problem, words) in problems) for (mode in listOf(Mode.BLUETOOTH, Mode.PLAIN))
            check(OFF, ASK, OFF, null, words, ConnectionStatus(mode, Connection.BLUETOOTH, bluetooth = problem))
    }

    @Test fun `or if it's the only way`() {
        for ((problem, words) in problems) {
            val only = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, bluetooth = problem, isBluetoothSetUp = true)
            check(OFF, ASK, OFF, null, words, only)
            check(BUSY, OFF, OFF, null, null, only.copy(wifi = Wifi.SEARCHING))
            check(OFF, OFF, USE, Mode.WINUSB, null, only.copy(chosen = Connection.WIRED, isWorking = true, inUse = Mode.WINUSB, cable = Mode.WINUSB))
            check(OFF, OFF, OFF, null, null, only.copy(isBluetoothSetUp = false))
        }
    }

    @Test fun `keeps still while the app isn't open`() =
        check(READY, READY, OFF, null, null, ConnectionStatus(Mode.WIFI, null, wifi = Wifi.SEARCHING, isBluetoothSetUp = true))

    @Test fun `a phone that waits for the cable can pair again, as the PC leaves the cable of a removed phone alone`() {
        for (mode in listOf(Mode.WINUSB, Mode.MIDI)) {
            val waiting = ConnectionStatus(mode, Connection.WIRED, wifi = Wifi.UNPAIRED, isOverdue = true)
            assertEquals(Lights(Light.OFF, Light.OFF, Light.ASK, mode, Words.UNPAIRED), lights(waiting))
            // It usually works a moment later, and then this would only flash up.
            assertEquals(Lights(Light.OFF, Light.OFF, Light.BUSY, mode, null), lights(waiting.copy(isOverdue = false)))
            assertEquals(Lights(Light.READY, Light.OFF, Light.ASK, mode, Words.CODE), lights(waiting.copy(wifi = Wifi.PAIRING)))
        }
    }

    @Test fun `once the cable works, it doesn't matter that Wi-Fi isn't paired`() {
        val works = ConnectionStatus(Mode.WINUSB, Connection.WIRED, isWorking = true, inUse = Mode.WINUSB, wifi = Wifi.UNPAIRED, cable = Mode.WINUSB)
        assertEquals(null, lights(works).words)
    }

    @Test fun `without Wi-Fi, a removed phone is told to be added on the PC`() {
        val waiting = ConnectionStatus(Mode.WINUSB, Connection.WIRED, wifi = Wifi.SEARCHING, isStillRemoved = true)
        assertEquals(Lights(Light.READY, Light.OFF, Light.ASK, Mode.WINUSB, Words.ADD), lights(waiting))
        assertEquals(Words.CODE, lights(waiting.copy(wifi = Wifi.PAIRING)).words)
    }

    @Test fun `while it comes back by itself, it doesn't say that the PC doesn't know this phone`() {
        for (mode in listOf(Mode.AUTOMATIC, Mode.WIFI)) {
            val coming = ConnectionStatus(mode, Connection.WIFI, wifi = Wifi.UNPAIRED, isComingBack = true)
            assertEquals(Lights(Light.BUSY, Light.OFF, Light.OFF, null, null), lights(coming))
            assertEquals(Words.UNPAIRED, lights(coming.copy(isComingBack = false)).words)
            assertEquals(Words.CODE, lights(coming.copy(wifi = Wifi.PAIRING)).words)
        }
        val cable = ConnectionStatus(Mode.WINUSB, Connection.WIRED, wifi = Wifi.UNPAIRED, isComingBack = true, isOverdue = true)
        assertEquals(null, lights(cable).words)
    }

    @Test fun `Wi-Fi isn't ready if the PC doesn't know this phone there`() {
        val works = ConnectionStatus(Mode.AUTOMATIC, Connection.BLUETOOTH, isWorking = true, inUse = Mode.BLUETOOTH, wifi = Wifi.UNPAIRED, isBluetoothSetUp = true)
        assertEquals(Light.OFF, lights(works).wifi)
    }

    @Test fun `Automatic doesn't ask for anything while it plays on over another connection`() {
        val playing = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, inUse = Mode.BLUETOOTH, wifi = Wifi.UNPAIRED, isBluetoothSetUp = true)
        check(BUSY, USE, OFF, null, null, playing)
        assertEquals(Words.CODE, lights(playing.copy(wifi = Wifi.PAIRING)).words) // The PC asks for it right now.
        assertEquals(Words.UNPAIRED, lights(playing.copy(mode = Mode.WIFI)).words) // Chosen, so it matters.
        assertEquals(Words.UNPAIRED, lights(playing.copy(inUse = null)).words)
    }

    @Test fun `a new network is asked about at once, also while Bluetooth took over`() {
        val new = ConnectionStatus(Mode.AUTOMATIC, Connection.BLUETOOTH, isWorking = true, inUse = Mode.BLUETOOTH, wifi = Wifi.NEW_NETWORK, isBluetoothSetUp = true)
        check(ASK, USE, OFF, null, Words.NEW_NETWORK, new)
        check(ASK, BUSY, OFF, null, Words.NEW_NETWORK, new.copy(isWorking = false, inUse = null))
        check(ASK, OFF, OFF, null, Words.NEW_NETWORK, ConnectionStatus(Mode.WIFI, Connection.WIFI, wifi = Wifi.NEW_NETWORK))
        check(ASK, OFF, OFF, null, Words.NEW_NETWORK, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, wifi = Wifi.NEW_NETWORK, bluetooth = Bluetooth.OFF))
    }

    @Test fun `a new network doesn't matter while Wi-Fi isn't needed`() {
        val cable = ConnectionStatus(Mode.AUTOMATIC, Connection.WIRED, isWorking = true, inUse = Mode.WINUSB, wifi = Wifi.NEW_NETWORK, cable = Mode.WINUSB)
        check(OFF, OFF, USE, Mode.WINUSB, null, cable)
        check(OFF, USE, OFF, null, null, ConnectionStatus(Mode.PLAIN, Connection.BLUETOOTH, isWorking = true, inUse = Mode.PLAIN, wifi = Wifi.NEW_NETWORK, isBluetoothSetUp = true))
        val removed = ConnectionStatus(Mode.AUTOMATIC, null, wifi = Wifi.NEW_NETWORK, isBluetoothSetUp = true, leave = ModeSync.Leave.REMOVED, left = Mode.BLUETOOTH)
        check(OFF, ASK, OFF, null, Words.REMOVED, removed)
        check(OFF, OFF, BUSY, Mode.TETHERING, null, ConnectionStatus(Mode.TETHERING, Connection.WIFI, wifi = Wifi.NEW_NETWORK))
    }

    @Test fun `says what's used until the chosen connection works`() {
        val searching = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, inUse = Mode.BLUETOOTH, wifi = Wifi.SEARCHING, isBluetoothSetUp = true)
        assertEquals(Mode.BLUETOOTH, searching.meanwhile(isXInput = true))
        assertEquals(Mode.PLAIN, searching.meanwhile(isXInput = false)) // Padoru is closed on the PC.
        assertEquals(Mode.WIFI, searching.copy(chosen = Connection.WIRED, inUse = Mode.WIFI).meanwhile(isXInput = false))
        assertEquals(null, searching.copy(isWorking = true).meanwhile(isXInput = true))
        assertEquals(null, searching.copy(inUse = null).meanwhile(isXInput = false))
        assertEquals(null, searching.copy(chosen = null).meanwhile(isXInput = true))
    }

    /** From DirectInput to Automatic or XInput while Padoru is closed on the PC. */
    @Test fun `Bluetooth isn't used until Bluetooth works, but the cable can change its kind`() {
        val bluetooth = ConnectionStatus(Mode.AUTOMATIC, Connection.BLUETOOTH, inUse = Mode.BLUETOOTH, isBluetoothSetUp = true)
        assertEquals(null, bluetooth.meanwhile(isXInput = false))
        assertEquals(null, bluetooth.copy(mode = Mode.BLUETOOTH).meanwhile(isXInput = false))
        assertEquals(Mode.MIDI, ConnectionStatus(Mode.WINUSB, Connection.WIRED, inUse = Mode.MIDI, cable = Mode.MIDI).meanwhile(isXInput = false))
    }

    @Test fun `says to turn off USB Tethering only where that helps`() {
        for (mode in listOf(Mode.WIFI, Mode.WINUSB)) {
            for (inUse in listOf(Mode.TETHERING, Mode.BLUETOOTH, null)) assertEquals("$mode on $inUse", true, isTetheringInTheWay(mode, inUse, isSharing = true))
            assertEquals("$mode works", false, isTetheringInTheWay(mode, mode, isSharing = true))
            assertEquals("$mode without it", false, isTetheringInTheWay(mode, null, isSharing = false))
        }
        for (mode in Mode.values().filter { it != Mode.WIFI && it != Mode.WINUSB }) assertEquals("$mode", false, isTetheringInTheWay(mode, Mode.TETHERING, isSharing = true))
    }

    @Test fun `on a refused network, Wi-Fi is off, and only says so if nothing else can work`() {
        val quiet = ConnectionStatus(Mode.AUTOMATIC, Connection.BLUETOOTH, isWorking = true, inUse = Mode.BLUETOOTH, wifi = Wifi.REFUSED_NETWORK, isBluetoothSetUp = true)
        check(OFF, USE, OFF, null, null, quiet)
        check(OFF, BUSY, OFF, null, null, quiet.copy(isWorking = false, inUse = null))
        check(ASK, OFF, OFF, null, Words.REFUSED_NETWORK, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, wifi = Wifi.REFUSED_NETWORK))
        check(OFF, ASK, OFF, null, Words.BLUETOOTH_OFF, ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI, wifi = Wifi.REFUSED_NETWORK, bluetooth = Bluetooth.OFF, isBluetoothSetUp = true))
        check(ASK, USE, OFF, null, Words.REFUSED_NETWORK, quiet.copy(mode = Mode.WIFI, chosen = Connection.WIFI, isWorking = false)) // It was chosen.
    }
}
