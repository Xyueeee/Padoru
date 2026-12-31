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
    private var inUse: Connection? = null
    private var startedMs: Long? = null
    private var steadySince: Long? = null

    /** Whether the cable works while the user pairs over Wi-Fi, so that it goes on after that. */
    private var isCableKept = false

    /** How good the last connection was that worked. */
    private var reached = 0

    /** Whether a lost connection is waited for, although a worse one works. [choose] says which, but it isn't there. */
    var isWaiting = false
        private set

    /**
     * Forgets what happened before, so that Wi-Fi goes first again.
     *
     * @param inUse What works right now. It only stays if the user doesn't want to leave that for a better one.
     */
    fun reset(inUse: Connection? = null) {
        this.inUse = inUse
        current = Connection.WIFI
        startedMs = null
        steadySince = null
        reached = 0
        isCableKept = false
        isWaiting = false
    }

    /**
     * Call this regularly, as time matters too.
     *
     * @param isIdle Whether nobody plays right now. See [Idle].
     * @param moves What the user allows. Something that never worked doesn't count as a move.
     */
    fun choose(mode: Mode, isWired: Boolean, wifi: Wifi, bluetooth: Bluetooth, isIdle: Boolean, nowMs: Long, moves: ModeSync.Moves = ModeSync.Moves(up = true, down = true)): Connection {
        if (mode != Mode.AUTOMATIC) {
            reset() // So that it starts over once it's automatic again.
            return when (mode) {
                Mode.WINUSB, Mode.MIDI -> Connection.WIRED
                Mode.BLUETOOTH, Mode.PLAIN -> Connection.BLUETOOTH
                else -> Connection.WIFI
            }
        }
        inUse?.takeIf { !moves.up }?.let { current = it }
        inUse = null
        val started = startedMs ?: nowMs.also { startedMs = it }
        steadySince = if (wifi != Wifi.CONNECTED) null else steadySince ?: nowMs
        val isOnWorkingBluetooth = current == Connection.BLUETOOTH && bluetooth == Bluetooth.CONNECTED
        val isOnWorkingWifi = current == Connection.WIFI && (wifi == Wifi.CONNECTED || wifi == Wifi.TETHERED)
        val mayLeave = isIdle && moves.up
        val before = current
        val isPairing = wifi == Wifi.PAIRING
        current = when {
            isPairing -> Connection.WIFI // The user has to see the code. What works stays in use meanwhile.
            isWired && (mayLeave || isCableKept || !isOnWorkingBluetooth && !isOnWorkingWifi) -> Connection.WIRED
            wifi == Wifi.UNUSED && bluetooth != Bluetooth.UNAVAILABLE -> Connection.BLUETOOTH
            isOnWorkingBluetooth && !mayLeave -> Connection.BLUETOOTH
            wifi == Wifi.TETHERED || bluetooth == Bluetooth.UNAVAILABLE -> Connection.WIFI
            isOnWorkingBluetooth && steadySince.let { it == null || nowMs - it < STEADY_MS } -> Connection.BLUETOOTH
            wifi == Wifi.SEARCHING && (current != Connection.WIFI || nowMs - started >= FIND_MS) -> Connection.BLUETOOTH
            else -> Connection.WIFI
        }
        isCableKept = isWired && isPairing && (isCableKept || before == Connection.WIRED)
        val level = when {
            current == Connection.WIRED || wifi == Wifi.TETHERED -> 3
            current == Connection.WIFI -> 2
            else -> 1
        }
        isWaiting = !moves.down && level < reached && !isPairing
        if (isWaiting) {
            current = if (before == Connection.BLUETOOTH) Connection.WIFI else before
            return current
        }
        val isWorking = when (current) {
            Connection.WIRED -> isWired
            Connection.WIFI -> wifi == Wifi.CONNECTED || wifi == Wifi.TETHERED
            Connection.BLUETOOTH -> bluetooth == Bluetooth.CONNECTED
        }
        if (isWorking) reached = level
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

        /**
         * Whether it matters that the PC doesn't know this phone any more. Also in the cable's own modes, as the PC leaves the
         * cable of a removed phone alone, so only pairing again can bring that back.
         */
        fun hearsUnpaired(mode: Mode, isOnCable: Boolean) = rank(mode, isOnCable, isCableAllowed = true) > 0 || mode == Mode.WINUSB || mode == Mode.MIDI
    }
}
