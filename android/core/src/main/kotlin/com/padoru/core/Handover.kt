package com.padoru.core

import com.padoru.core.ConnectionChooser.Connection

/**
 * Keeps an old connection in use until the new one has worked for a moment, so that changing it doesn't interrupt a game.
 * Both send the same input meanwhile, and the PC only takes one of them. It does the same, in its Handover.cs.
 */
class Handover {
    /** The connection to use next to the chosen one, or null. */
    var kept: Connection? = null
        private set

    /** Another one to use as well, while the cable is about to change its mode. The PC waits for this one. */
    var helper: Connection? = null
        private set
    private var old: Connection? = null
    private var isLeaving = false
    private var leavingSince: Long? = null
    private var steadySince: Long? = null
    private var goneSince: Long? = null

    /** Call this when another connection is chosen, with the one that worked until now. */
    fun start(old: Connection) {
        if (isLeaving && old == this.old) return
        stop()
        this.old = old
    }

    /** Call this when the PC is about to let go of this connection, which still works. */
    fun leave(old: Connection) {
        start(old)
        isLeaving = true
    }

    fun stop() {
        kept = null
        helper = null
        isLeaving = false
        leavingSince = null
        old = null
        steadySince = null
        goneSince = null
    }

    /**
     * Call this regularly. Returns [kept].
     *
     * @param isNewWorking Whether the chosen one works, in the way that the user chose.
     * @param working All that could send input now, chosen or not.
     * @param mayUseBluetooth Whether that would connect without the user's help.
     */
    fun update(mode: Mode, isNewWorking: Boolean, working: Set<Connection>, nowMs: Long, mayUseBluetooth: Boolean = false): Connection? {
        val before = old ?: return null
        val canHelp = when {
            Connection.WIFI in working -> Connection.WIFI
            before == Connection.WIRED && mayUseBluetooth -> Connection.BLUETOOTH
            else -> null
        }
        val since = leavingSince ?: nowMs
        if (isLeaving && before in working && nowMs - since < LEAVING_MS) {
            leavingSince = since
            helper = canHelp
            kept = before
            return kept
        }
        isLeaving = false
        // The PC takes the cable for the chosen mode once this helps out.
        val isCableNext = mode == Mode.WINUSB || mode == Mode.MIDI || mode == Mode.TETHERING
        helper = canHelp.takeIf { isCableNext && !isNewWorking && before == Connection.WIRED && before in working }
        // The cable can only be used in one way at a time, so that one ends before the next can start.
        if (before !in working && canHelp != null) old = canHelp
        steadySince = if (isNewWorking) steadySince ?: nowMs else null
        val isSteady = steadySince?.let { nowMs - it >= if (mode == Mode.PLAIN) 0 else STEADY_MS } ?: false
        // It may come back, such as Bluetooth after looking at Android's settings.
        goneSince = if (old in working) null else goneSince ?: nowMs
        kept = old
        if (isSteady || goneSince.let { it != null && nowMs - it >= GONE_MS }) stop()
        return kept
    }

    private companion object {
        const val STEADY_MS = 2_000L
        const val LEAVING_MS = 10_000L
        const val GONE_MS = 60_000L
    }
}
