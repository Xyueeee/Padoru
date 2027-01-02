package com.padoru.core

import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionStatus.Bluetooth
import com.padoru.core.ConnectionStatus.Wifi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuTest {
    private val fresh = ConnectionStatus(Mode.AUTOMATIC, Connection.WIFI)

    private fun check(wifi: RowState, bluetooth: RowState, cable: RowState, status: ConnectionStatus) =
        assertEquals(RowStates(wifi, bluetooth, cable), rowStates(status))

    @Test fun `without a PC, nothing is connecting`() {
        val bluetooth = ConnectionStatus(Mode.BLUETOOTH, Connection.BLUETOOTH, hasBluetoothPc = false)
        assertEquals(RowState.NOT_CONNECTED, rowStates(bluetooth).bluetooth)
        assertEquals(RowState.CONNECTING, rowStates(bluetooth.copy(hasBluetoothPc = true)).bluetooth)
        assertEquals(RowState.NOT_ALLOWED, rowStates(bluetooth.copy(bluetooth = Bluetooth.NO_PERMISSION)).bluetooth)
        assertEquals(RowState.NOT_CONNECTED, rowStates(ConnectionStatus(Mode.WIFI, Connection.WIFI)).wifi)
        assertEquals(RowState.CONNECTING, rowStates(ConnectionStatus(Mode.WIFI, Connection.WIFI, wifi = Wifi.SEARCHING)).wifi)
    }

    @Test fun `nothing is set up yet`() = check(RowState.NOT_SET_UP, RowState.NOT_SET_UP, RowState.NOT_CONNECTED, fresh)

    @Test fun `in use, ready and connecting`() {
        val all = fresh.copy(isWorking = true, inUse = Mode.WIFI, wifi = Wifi.CONNECTED, isBluetoothSetUp = true)
        check(RowState.USE, RowState.READY, RowState.NOT_CONNECTED, all)
        check(RowState.READY, RowState.READY, RowState.USE, all.copy(chosen = Connection.WIRED, inUse = Mode.WINUSB, cable = Mode.WINUSB))
        check(RowState.USE, RowState.CONNECTING, RowState.NOT_CONNECTED, all.copy(mode = Mode.BLUETOOTH, chosen = Connection.BLUETOOTH, isWorking = false))
    }

    @Test fun `says what's wrong with Bluetooth, also while it isn't chosen`() {
        for ((problem, state) in mapOf(
            Bluetooth.NO_PERMISSION to RowState.NOT_ALLOWED, Bluetooth.OFF to RowState.TURNED_OFF,
            Bluetooth.BLOCKED to RowState.BLOCKED, Bluetooth.UNSUPPORTED to RowState.UNSUPPORTED,
        )) {
            check(RowState.USE, state, RowState.NOT_CONNECTED, fresh.copy(isWorking = true, inUse = Mode.WIFI, wifi = Wifi.CONNECTED, bluetooth = problem))
            check(RowState.NOT_SET_UP, state, RowState.NOT_CONNECTED, ConnectionStatus(Mode.BLUETOOTH, Connection.BLUETOOTH, bluetooth = problem))
        }
    }

    @Test fun `says what the user has to do, on the connection it's about`() {
        check(RowState.CODE, RowState.NOT_SET_UP, RowState.NOT_CONNECTED, fresh.copy(wifi = Wifi.PAIRING))
        check(RowState.UNPAIRED, RowState.NOT_SET_UP, RowState.NOT_CONNECTED, fresh.copy(wifi = Wifi.UNPAIRED))
        check(RowState.UNPAIRED, RowState.USE, RowState.NOT_CONNECTED, ConnectionStatus(Mode.BLUETOOTH, Connection.BLUETOOTH, isWorking = true, inUse = Mode.BLUETOOTH, wifi = Wifi.UNPAIRED, isBluetoothSetUp = true))
        for ((leave, state) in mapOf(ModeSync.Leave.REMOVED to RowState.REMOVED, ModeSync.Leave.FULL to RowState.FULL, ModeSync.Leave.REPLACED to RowState.REPLACED))
            check(RowState.READY, RowState.NOT_SET_UP, state, ConnectionStatus(Mode.AUTOMATIC, null, wifi = Wifi.SEARCHING, leave = leave, left = Mode.WINUSB))
    }

    @Test fun `says how Wi-Fi is on this network, also while it isn't used`() {
        val other = ConnectionStatus(Mode.BLUETOOTH, Connection.BLUETOOTH, isWorking = true, inUse = Mode.BLUETOOTH, isBluetoothSetUp = true)
        check(RowState.NEW_NETWORK, RowState.USE, RowState.NOT_CONNECTED, other.copy(wifi = Wifi.NEW_NETWORK))
        check(RowState.REFUSED_NETWORK, RowState.USE, RowState.NOT_CONNECTED, other.copy(wifi = Wifi.REFUSED_NETWORK))
    }

    @Test fun `every word has a state, so no row stays empty`() {
        for (words in Words.entries) assertTrue(stateOf(words) != RowState.READY)
        assertEquals(Words.entries.size, Words.entries.map(::stateOf).toSet().size)
    }

    @Test fun `turning Automatic off keeps what's in use`() {
        for (mode in Mode.entries - Mode.AUTOMATIC) assertEquals(mode, withoutAutomatic(fresh.copy(inUse = mode, wifi = Wifi.SEARCHING)))
    }

    @Test fun `without anything in use, it stays with what the phone knows`() {
        assertEquals(Mode.WINUSB, withoutAutomatic(fresh.copy(cable = Mode.WINUSB, wifi = Wifi.SEARCHING)))
        assertEquals(Mode.MIDI, withoutAutomatic(fresh.copy(leave = ModeSync.Leave.REMOVED, left = Mode.MIDI, wifi = Wifi.SEARCHING)))
        assertEquals(Mode.WIFI, withoutAutomatic(fresh.copy(wifi = Wifi.SEARCHING, isBluetoothSetUp = true)))
        assertEquals(Mode.BLUETOOTH, withoutAutomatic(fresh.copy(isBluetoothSetUp = true)))
        assertEquals(Mode.WIFI, withoutAutomatic(fresh))
    }

    @Test fun `the lights open the first page, and back closes it`() {
        val menu = MenuPath()
        assertNull(menu.page)
        assertFalse("then back is Android's", menu.back())
        menu.open(Page.CONNECTION)
        assertEquals(Page.CONNECTION, menu.page)
        assertTrue(menu.back())
        assertNull(menu.page)
    }

    @Test fun `back closes one page at a time`() {
        val menu = MenuPath()
        for (page in listOf(Page.CONNECTION, Page.PCS, Page.UNPAIR)) menu.open(page)
        val seen = generateSequence { menu.page?.also { menu.back() } }.toList()
        assertEquals(listOf(Page.UNPAIR, Page.PCS, Page.CONNECTION), seen)
    }

    @Test fun `a page of the list on the left starts over`() {
        val menu = MenuPath()
        for (page in listOf(Page.CONNECTION, Page.CABLE, Page.SETTINGS)) menu.open(page)
        assertEquals(Page.SETTINGS, menu.section)
        menu.back()
        assertNull(menu.page)
    }

    @Test fun `the list on the left shows where a page belongs`() {
        val menu = MenuPath()
        menu.open(Page.CONNECTION)
        menu.open(Page.CABLE)
        assertEquals(Page.CONNECTION, menu.section)
    }

    @Test fun `opening the same page again doesn't add it twice`() {
        val menu = MenuPath()
        for (page in listOf(Page.CONNECTION, Page.PCS, Page.PCS)) menu.open(page)
        menu.back()
        assertEquals(Page.CONNECTION, menu.page)
    }

    @Test fun `help that comes by itself has the pages it belongs to behind it`() {
        val menu = MenuPath()
        menu.open(Page.HELP_MIDI)
        assertEquals(Page.CONNECTION, menu.section)
        menu.back()
        assertEquals(Page.CABLE, menu.page)
        menu.back()
        assertEquals(Page.CONNECTION, menu.page)
    }

    @Test fun `it's still open after the theme changed`() {
        val menu = MenuPath()
        for (page in listOf(Page.CONNECTION, Page.CABLE, Page.HELP_MIDI)) menu.open(page)
        val again = MenuPath(menu.toString())
        assertEquals(Page.HELP_MIDI, again.page)
        again.back()
        assertEquals(Page.CABLE, again.page)
        assertNull(MenuPath("").page)
        assertNull("saved by another version", MenuPath("CONNECTION,GONE").page)
    }

    @Test fun `help for the cable closes once it works`() {
        for (help in listOf(Page.HELP_MIDI, Page.HELP_FILES)) {
            val menu = MenuPath()
            menu.open(help)
            menu.update(Mode.MIDI, isWired = false)
            assertEquals(help, menu.page)
            menu.update(Mode.MIDI, isWired = true)
            assertNull("nothing was open before", menu.page)
        }
    }

    @Test fun `if the user went there, it goes back to where they were`() {
        val menu = MenuPath()
        for (page in listOf(Page.CONNECTION, Page.CABLE, Page.HELP_MIDI)) menu.open(page)
        menu.update(Mode.MIDI, isWired = false)
        menu.update(Mode.MIDI, isWired = true)
        assertEquals(Page.CABLE, menu.page)
    }

    @Test fun `it also closes if another connection is chosen`() {
        val menu = MenuPath()
        menu.open(Page.HELP_MIDI)
        menu.update(Mode.AUTOMATIC, isWired = false)
        menu.update(Mode.MIDI, isWired = false)
        assertEquals("the PC only just said it", Page.HELP_MIDI, menu.page)
        menu.update(Mode.WIFI, isWired = false)
        assertNull(menu.page)
    }

    @Test fun `help for the Bluetooth permission closes once it's allowed`() {
        val menu = MenuPath()
        for (page in listOf(Page.CONNECTION, Page.BLUETOOTH, Page.HELP_PERMISSION)) menu.open(page)
        menu.update(Mode.BLUETOOTH, isWired = true, mayUseBluetooth = false)
        assertEquals("the cable has nothing to do with it", Page.HELP_PERMISSION, menu.page)
        menu.update(Mode.BLUETOOTH, isWired = false, mayUseBluetooth = true)
        assertEquals(Page.BLUETOOTH, menu.page)
    }

    @Test fun `other pages stay open whatever happens`() {
        for (page in Page.entries - Page.HELP_MIDI - Page.HELP_FILES - Page.HELP_PERMISSION) {
            val menu = MenuPath()
            menu.open(page)
            menu.update(Mode.MIDI, isWired = false)
            menu.update(Mode.WIFI, isWired = true, mayUseBluetooth = true)
            assertEquals(page, menu.page)
        }
    }

    @Test fun `everything has one place`() {
        fun behind(page: Page) = MenuPath().apply { open(page); back() }.page
        assertEquals(Page.PCS, behind(Page.HELP_PAIR))
        assertEquals(Page.PCS, behind(Page.UNPAIR))
        assertEquals(Page.CONNECTION, behind(Page.NETWORK))
        assertEquals(Page.SETTINGS, behind(Page.THEME))
    }

    @Test fun `a page that Help leads to goes back to Help`() {
        val path = MenuPath()
        path.open(Page.HELP)
        path.open(Page.HELP_WINUSB)
        assertEquals(Page.HELP, path.section)
        assertTrue(path.back())
        assertEquals(Page.HELP, path.page)
    }

    @Test fun `the pages about the layout`() {
        for (page in listOf(Page.NEW, Page.PROFILE)) assertEquals(Page.LAYOUT, page.parent)
        for (page in listOf(Page.RENAME, Page.DELETE)) assertEquals(Page.PROFILE, page.parent)
        assertNull(Page.LAYOUT.parent)
    }
}
