package com.padoru.core

import com.padoru.core.ConnectionStatus.Bluetooth
import com.padoru.core.ConnectionStatus.Wifi

/** What the menu says about one kind of connection. */
enum class RowState {
    USE, READY, CONNECTING, NOT_SET_UP,

    /** The PC can't be reached through the cable, and this phone can't tell why. Or it's chosen, but there's no PC yet. */
    NOT_CONNECTED,

    /** What the user has to do something about, as in [Words]. */
    CODE, REMOVED, FULL, REPLACED, NOT_ALLOWED, TURNED_OFF, BLOCKED, UNSUPPORTED, UNPAIRED, ADD, NEW_NETWORK, REFUSED_NETWORK,
}

data class RowStates(val wifi: RowState, val bluetooth: RowState, val cable: RowState)

/** Goes by the [lights], so that the menu never says anything else than they do. */
fun rowStates(status: ConnectionStatus): RowStates {
    val lights = lights(status)
    fun state(light: Light, off: RowState, hasPc: Boolean = true) = when (light) {
        Light.USE -> RowState.USE
        Light.READY -> RowState.READY
        Light.BUSY -> if (hasPc) RowState.CONNECTING else RowState.NOT_CONNECTED
        Light.ASK -> lights.words?.let(::stateOf) ?: RowState.CONNECTING
        Light.OFF -> off
    }
    return RowStates(
        wifi = state(
            lights.wifi,
            when (status.wifi) {
                Wifi.UNPAIRED -> RowState.UNPAIRED
                Wifi.NEW_NETWORK -> RowState.NEW_NETWORK
                Wifi.REFUSED_NETWORK -> RowState.REFUSED_NETWORK
                Wifi.SEARCHING -> RowState.NOT_CONNECTED
                else -> RowState.NOT_SET_UP
            },
            hasPc = status.wifi != Wifi.NONE,
        ),
        bluetooth = state(
            lights.bluetooth,
            when (status.bluetooth) {
                Bluetooth.FINE -> RowState.NOT_SET_UP
                Bluetooth.NO_PERMISSION -> RowState.NOT_ALLOWED
                Bluetooth.OFF -> RowState.TURNED_OFF
                Bluetooth.BLOCKED -> RowState.BLOCKED
                Bluetooth.UNSUPPORTED -> RowState.UNSUPPORTED
            },
            hasPc = status.hasBluetoothPc,
        ),
        cable = state(lights.cable, RowState.NOT_CONNECTED),
    )
}

fun stateOf(words: Words): RowState = when (words) {
    Words.CODE -> RowState.CODE
    Words.REMOVED -> RowState.REMOVED
    Words.FULL -> RowState.FULL
    Words.REPLACED -> RowState.REPLACED
    Words.PERMISSION -> RowState.NOT_ALLOWED
    Words.BLUETOOTH_OFF -> RowState.TURNED_OFF
    Words.BLOCKED -> RowState.BLOCKED
    Words.UNSUPPORTED -> RowState.UNSUPPORTED
    Words.UNPAIRED -> RowState.UNPAIRED
    Words.ADD -> RowState.ADD
    Words.NEW_NETWORK -> RowState.NEW_NETWORK
    Words.REFUSED_NETWORK -> RowState.REFUSED_NETWORK
}

/** The mode for when the user turns Automatic off. It stays with what's in use, so that never interrupts a game. */
fun withoutAutomatic(status: ConnectionStatus): Mode = status.inUse ?: status.left ?: status.cable
    ?: if (status.wifi == Wifi.NONE && status.isBluetoothSetUp) Mode.BLUETOOTH else Mode.WIFI

/** @property parent The page behind it, or null for those in the list on the left. */
enum class Page(val parent: Page? = null) {
    CONNECTION,
    BLUETOOTH(CONNECTION), CABLE(CONNECTION), PCS(CONNECTION),
    UNPAIR(PCS),
    NETWORK(CONNECTION),
    HELP_WINUSB(CABLE), HELP_MIDI(CABLE), HELP_FILES(CABLE),
    HELP_PAIR(PCS), HELP_PERMISSION(BLUETOOTH),
    LAYOUT,
    NEW(LAYOUT), IMPORT(LAYOUT), BACKUPS(LAYOUT), PROFILE(LAYOUT),
    RENAME(PROFILE), DELETE(PROFILE), BACKUP(PROFILE),
    MACROS,
    SETTINGS,
    THEME(SETTINGS),
    HELP,
    ANSWER(HELP),
}

/**
 * Which pages of the menu are open, one behind the other.
 *
 * @param saved What [toString] said before Android started the screen again.
 */
class MenuPath(saved: String = "") {
    private val pages = saved.split(",").mapNotNull { name -> Page.entries.find { it.name == name } }
        .takeIf { it.joinToString(",") == saved }.orEmpty().toMutableList()

    /** Whether the menu was closed before this help came. */
    private var cameByItself = false

    /** The mode since the help is open, or null if [update] wasn't called since. */
    private var helpedMode: Mode? = null

    /** The one that's shown, or null if the menu is closed. */
    val page: Page? get() = pages.lastOrNull()

    /** The one that's marked in the list on the left. */
    val section: Page? get() = pages.firstOrNull()

    fun open(page: Page) {
        if (page == this.page) return
        cameByItself = pages.isEmpty()
        helpedMode = null
        if (page.parent == null) pages.clear()
        if (pages.isEmpty()) pages += generateSequence(page.parent) { it.parent }.toList().reversed()
        pages += page
    }

    /** Closes the page. Returns false if there was none, so that Android decides what Back does. */
    fun back(): Boolean = pages.removeLastOrNull() != null

    fun close() = pages.clear()

    /** Call this all the time. Closes the help for the cable or the Bluetooth permission once it isn't needed any more. */
    fun update(mode: Mode, isWired: Boolean, mayUseBluetooth: Boolean = false) {
        val before = helpedMode
        helpedMode = mode
        val isOver = when (page) {
            Page.HELP_MIDI, Page.HELP_FILES -> isWired || before != null && mode != before && mode != Mode.MIDI
            Page.HELP_PERMISSION -> mayUseBluetooth
            else -> false
        }
        if (isOver) if (cameByItself) close() else back()
    }

    override fun toString() = pages.joinToString(",")
}
