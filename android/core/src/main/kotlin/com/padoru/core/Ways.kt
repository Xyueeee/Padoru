package com.padoru.core

/**
 * On which networks the PC can be heard now, the one that the phone shares over the cable or another one.
 *
 * With both there, an answer can come back on the other one than the question went out on. So it's the PC's beacons that say
 * what can be used, not where an answer came from.
 */
class Ways {
    private var cableMs: Long? = null
    private var otherMs: Long? = null

    /** Call this for every beacon of the picked PC. */
    fun heard(isOnCable: Boolean, nowMs: Long) {
        if (isOnCable) cableMs = nowMs else otherMs = nowMs
    }

    /** Whether an answer from there is about a way that the user chose. */
    fun mayUse(mode: Mode, isOnCable: Boolean, nowMs: Long): Boolean {
        if (ConnectionChooser.rank(mode, isOnCable, isCableAllowed = true) > 0) return true
        val heardMs = (if (isOnCable) otherMs else cableMs) ?: return false
        return nowMs - heardMs < KEEP_MS && ConnectionChooser.rank(mode, !isOnCable, isCableAllowed = true) > 0
    }

    private companion object {
        const val KEEP_MS = 1_000L
    }
}
