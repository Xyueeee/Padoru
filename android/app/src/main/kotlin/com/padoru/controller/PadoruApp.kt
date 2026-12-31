package com.padoru.controller

import android.app.Application
import android.content.Context
import com.padoru.core.FirstStart
import com.padoru.core.Mode
import com.padoru.core.ModeSync
import com.padoru.core.ProfileStore
import java.io.File

class PadoruApp : Application() {
    val modes by lazy {
        val prefs = getSharedPreferences("mode", Context.MODE_PRIVATE)
        val saved = Mode.entries.getOrNull(prefs.getInt("mode", 0)) ?: Mode.AUTOMATIC
        ModeSync(saved, prefs.getBoolean("is_new", false)) { mode, isNew ->
            prefs.edit().putInt("mode", mode.ordinal).putBoolean("is_new", isNew).apply()
        }.apply {
            isTablet = { resources.configuration.smallestScreenWidthDp >= TABLET_DP }
            moves = ModeSync.Moves(up = prefs.getBoolean("up", true), down = prefs.getBoolean("down", true))
            removedFrom = Mode.entries.getOrNull(prefs.getInt("removed_from", -1))
            saveRemoved = { prefs.edit().putInt("removed_from", it?.ordinal ?: -1).apply() }
            saveMoves = { prefs.edit().putBoolean("up", it.up).putBoolean("down", it.down).apply() }
        }
    }

    /** Shared by the whole app: Android allows one gamepad registration, and cleaning one up can outlive a screen. */
    val gamepad by lazy { BluetoothGamepad(this, modes, wifi.phoneId) }
    val wifi by lazy { WifiGamepad(this, modes) }
    val usb by lazy { UsbGamepad(this, modes, wifi.phoneId) }
    val profiles by lazy { ProfileStore(File(filesDir, "profiles")) }

    /** Whether the guide of the first start is still open. */
    var isFirstStart: Boolean
        get() = guidePrefs.getBoolean(IS_OPEN, false)
        set(value) = guidePrefs.edit().putBoolean(IS_OPEN, value).apply()
    private val guidePrefs by lazy { getSharedPreferences("guide", Context.MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        // First, as everything else saves something as soon as it's used.
        if (guidePrefs.contains(IS_OPEN)) return
        val info = packageManager.getPackageInfo(packageName, 0)
        val hasSettings = File(dataDir, "shared_prefs").list().orEmpty().any { it != "guide.xml" }
        isFirstStart = FirstStart.isWanted(null, isNewInstall = info.firstInstallTime == info.lastUpdateTime, hasSettings)
    }

    private companion object {
        const val IS_OPEN = "is_open"

        const val TABLET_DP = 600 // What Android itself goes by.
    }
}
