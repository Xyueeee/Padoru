package com.padoru.controller

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.padoru.core.FirstStart
import com.padoru.core.Macros
import com.padoru.core.Mode
import com.padoru.core.ModeSync
import com.padoru.core.ProfileStore
import com.padoru.core.Profiles
import com.padoru.core.SavedGroups
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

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
    val backups by lazy { BackupLink(this, wifi, usb) }
    val vibrate by lazy { Vibrate(this) }
    val profiles by lazy {
        val prefs = getSharedPreferences("profiles", Context.MODE_PRIVATE)
        Profiles(
            ProfileStore(File(filesDir, "profiles")),
            prefs.getString("chosen", null),
            disk, ::newId,
            onChosen = { prefs.edit().putString("chosen", it).apply() },
            onFailed = ::sayNotSaved,
        )
    }
    val groups by lazy { SavedGroups(ProfileStore(File(filesDir, "groups")), disk, ::newId, ::sayNotSaved) }
    val pictures by lazy { Pictures(this) }
    val fonts by lazy { Fonts(this) { pictures.changed() } }
    val macros by lazy { Macros(File(filesDir, "macros"), disk, ::newId, ::sayNotSaved) }
    private val disk by lazy { Executors.newSingleThreadExecutor() }

    private fun newId() = UUID.randomUUID().toString().replace("-", "").take(16)

    private fun sayNotSaved() {
        Handler(Looper.getMainLooper()).post { Toast.makeText(this, getString(R.string.not_saved), Toast.LENGTH_LONG).show() }
    }

    /** Whether the guide of the first start is still open. */
    var isFirstStart: Boolean
        get() = guidePrefs.getBoolean(IS_OPEN, false)
        set(value) = guidePrefs.edit().putBoolean(IS_OPEN, value).apply()
    private val guidePrefs by lazy { getSharedPreferences("guide", Context.MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        pictures.clean(listOf("profiles", "groups").map { File(filesDir, it) })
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
