package com.padoru.controller

import android.app.Application
import android.content.Context
import com.padoru.core.Mode
import com.padoru.core.ModeSync

class PadoruApp : Application() {
    val modes by lazy {
        val prefs = getSharedPreferences("mode", Context.MODE_PRIVATE)
        val saved = Mode.entries.getOrNull(prefs.getInt("mode", 0)) ?: Mode.AUTOMATIC
        ModeSync(saved, prefs.getBoolean("is_new", false)) { mode, isNew ->
            prefs.edit().putInt("mode", mode.ordinal).putBoolean("is_new", isNew).apply()
        }.apply {
            isTablet = { resources.configuration.smallestScreenWidthDp >= TABLET_DP }
            moves = ModeSync.Moves(up = prefs.getBoolean("up", true), down = prefs.getBoolean("down", true))
            saveMoves = { prefs.edit().putBoolean("up", it.up).putBoolean("down", it.down).apply() }
        }
    }

    /** Shared by the whole app: Android allows one gamepad registration, and cleaning one up can outlive a screen. */
    val gamepad by lazy { BluetoothGamepad(this, modes, wifi.phoneId) }
    val wifi by lazy { WifiGamepad(this, modes) }
    val usb by lazy { UsbGamepad(this, modes, wifi.phoneId) }

    private companion object {
        const val TABLET_DP = 600 // What Android itself goes by.
    }
}
