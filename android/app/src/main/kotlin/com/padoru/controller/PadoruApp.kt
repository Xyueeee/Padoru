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
        }
    }

    /** Shared by the whole app: Android allows one gamepad registration, and cleaning one up can outlive a screen. */
    val gamepad by lazy { BluetoothGamepad(this, modes) }
    val wifi by lazy { WifiGamepad(this, modes) }
    val usb by lazy { UsbGamepad(this, modes, wifi.phoneId) }
}
