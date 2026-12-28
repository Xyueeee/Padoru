package com.padoru.controller

import android.app.Application

class PadoruApp : Application() {
    /** Shared by the whole app: Android allows one gamepad registration, and cleaning one up can outlive a screen. */
    val gamepad by lazy { BluetoothGamepad(this) }
    val wifi by lazy { WifiGamepad(this) }
}
