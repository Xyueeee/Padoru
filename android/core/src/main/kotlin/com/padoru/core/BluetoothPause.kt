package com.padoru.core

/**
 * Says when to let go of Bluetooth because something else, such as quick settings, is in front of the app.
 *
 * Some phones (Galaxy S24+, Android 17) can't be a gamepad again until they restart if Bluetooth is switched off while
 * an app is one. By the time Android tells the app, it's too late, so it lets go before the user can reach the switch.
 */
class BluetoothPause {

    var isPaused = false
        private set
    private var hiddenSinceMs: Long? = null

    /**
     * Call this regularly.
     *
     * @param isConnected Whether a PC is using the gamepad. If none is, the user may be pairing, and those prompts are
     * in front of the app as well, so it never pauses then.
     * @return whether [isPaused] changed.
     */
    fun update(isInFront: Boolean, isConnected: Boolean, nowMs: Long): Boolean {
        val was = isPaused
        if (isInFront) {
            hiddenSinceMs = null
            isPaused = false
        } else {
            val since = hiddenSinceMs ?: nowMs.also { hiddenSinceMs = it }
            if (isConnected && nowMs - since >= DELAY_MS) isPaused = true
        }
        return isPaused != was
    }

    companion object {
        /** Focus is also gone for a moment when the app opens one of its own menus. */
        const val DELAY_MS = 200L
    }
}
