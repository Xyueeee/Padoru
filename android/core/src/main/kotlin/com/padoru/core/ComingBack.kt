package com.padoru.core

/** After the PC removed this phone, and the user asked here to be back. The PC also unpaired it, which only matters for Wi-Fi. */
object ComingBack {
    /** On the cable and on Bluetooth, the phone can say by itself that it wants back. This is how long that may take. */
    private const val OTHER_WAY_MS = 5000L

    /**
     * Whether to pair over Wi-Fi again now, once the PC said that it doesn't know this phone.
     *
     * @param left What was used until the PC removed it, if anything.
     * @param isStillAway Whether the PC didn't take it back yet.
     */
    fun shouldPair(mode: Mode, left: Mode?, isStillAway: Boolean, sinceMs: Long): Boolean = when {
        mode.isBluetooth -> false
        listOf(mode, left).any { it == Mode.WIFI || it == Mode.TETHERING } -> true
        else -> isStillAway && sinceMs >= OTHER_WAY_MS
    }

    /** Whether the PC uses this phone, by what it says on the cable. Before it knows who's there, it says a mode that isn't used there. */
    fun isTakenBack(theirs: ModeSync.State): Boolean = theirs.leave == null && (theirs.mode != Mode.PLAIN || theirs.isNew)
}
