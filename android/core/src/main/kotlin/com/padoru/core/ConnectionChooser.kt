package com.padoru.core

/**
 * Decides which one connection to use: what the user chose, or if that's [Mode.AUTOMATIC], the cable if it's plugged in, else Wi-Fi, else Bluetooth.
 *
 * It only uses what works without the user's help: nothing here asks to pair or to change a setting.
 *
 * A lost connection is replaced at once. If Wi-Fi is back before Bluetooth connected, it's used again. A working one is only
 * left for a better one while nobody plays, and for Wi-Fi only once that's steady.
 */
class ConnectionChooser {
    enum class Connection { WIRED, WIFI, BLUETOOTH }

    /** [UNUSED] if no PC was picked for it. [TETHERED] is connected too, but through the cable, so nothing goes before it. */
    enum class Wifi { UNUSED, SEARCHING, PAIRING, CONNECTED, TETHERED }

    /** [UNAVAILABLE] if it's off, not allowed, or never worked with this PC, as it would need the user's help then. */
    enum class Bluetooth { UNAVAILABLE, READY, CONNECTED }

    private var current = Connection.WIFI
    private var startedMs: Long? = null
    private var steadySince: Long? = null

    /** Forgets what happened before, so that Wi-Fi goes first again. */
    fun reset() {
        current = Connection.WIFI
        startedMs = null
        steadySince = null
    }

    /**
     * Call this regularly, as time matters too.
     *
     * @param isIdle Whether nobody plays right now. See [Idle].
     */
    fun choose(mode: Mode, isWired: Boolean, wifi: Wifi, bluetooth: Bluetooth, isIdle: Boolean, nowMs: Long): Connection {
        if (mode != Mode.AUTOMATIC) {
            reset() // So that it starts over once it's automatic again.
            return when (mode) {
                Mode.WINUSB, Mode.MIDI -> Connection.WIRED
                Mode.BLUETOOTH, Mode.PLAIN -> Connection.BLUETOOTH
                else -> Connection.WIFI
            }
        }
        val started = startedMs ?: nowMs.also { startedMs = it }
        steadySince = if (wifi != Wifi.CONNECTED) null else steadySince ?: nowMs
        val isOnWorkingBluetooth = current == Connection.BLUETOOTH && bluetooth == Bluetooth.CONNECTED
        val isOnWorkingWifi = current == Connection.WIFI && (wifi == Wifi.CONNECTED || wifi == Wifi.TETHERED)
        current = when {
            isWired && (isIdle || !isOnWorkingBluetooth && !isOnWorkingWifi) -> Connection.WIRED
            wifi == Wifi.PAIRING -> Connection.WIFI // The user has to see the code.
            wifi == Wifi.UNUSED && bluetooth != Bluetooth.UNAVAILABLE -> Connection.BLUETOOTH
            isOnWorkingBluetooth && !isIdle -> Connection.BLUETOOTH
            wifi == Wifi.TETHERED || bluetooth == Bluetooth.UNAVAILABLE -> Connection.WIFI
            isOnWorkingBluetooth && steadySince.let { it == null || nowMs - it < STEADY_MS } -> Connection.BLUETOOTH
            wifi == Wifi.SEARCHING && (current != Connection.WIFI || nowMs - started >= FIND_MS) -> Connection.BLUETOOTH
            else -> Connection.WIFI
        }
        return current
    }

    companion object {
        /** How long Wi-Fi may take to find the PC after starting over. */
        private const val FIND_MS = 2_000L
        private const val STEADY_MS = 5_000L

        /** Whether to use a PC without the user picking it. Sharing the phone's network with it over the cable says enough. */
        fun shouldPick(pc: String, picked: String?, mode: Mode, isOnCable: Boolean, isPaired: Boolean) =
            isOnCable && pc != picked && (mode == Mode.TETHERING || mode == Mode.AUTOMATIC && picked == null && isPaired)

        /**
         * How good a way to the PC is for input, through the network that the phone shares over the cable or another one. 0
         * if it's not what the user chose. It can still carry a new mode then.
         */
        fun rank(mode: Mode, isOnCable: Boolean, isCableAllowed: Boolean): Int = when (mode) {
            Mode.AUTOMATIC -> if (!isOnCable) 1 else if (isCableAllowed) 2 else 0
            Mode.TETHERING -> if (isOnCable && isCableAllowed) 1 else 0
            Mode.WIFI -> if (isOnCable) 0 else 1
            else -> 0
        }
    }
}
