package com.padoru.controller

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import android.view.Surface
import android.view.WindowManager

/** How the app behaves while it's open. The names are saved. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Whether notifications are blocked. That also needs [Quiet.isAllowed]. */
    var isQuiet
        get() = prefs.getBoolean("quiet", false)
        set(value) = prefs.edit().putBoolean("quiet", value).apply()

    /** Whether the screen never goes off by itself. */
    var staysOn
        get() = prefs.getBoolean("staysOn", true)
        set(value) = prefs.edit().putBoolean("staysOn", value).apply()

    /** The way the phone is always held, see [sideOf]. Null turns with it. */
    var side: Int?
        get() = prefs.getInt("side", -1).takeIf { it >= 0 }
        set(value) = prefs.edit().putInt("side", value ?: -1).apply()

    /** Whether [Quiet] turned Do not disturb on. Saved, as the app can be closed without any warning. */
    var isBlocking
        get() = prefs.getBoolean("blocking", false)
        set(value) = prefs.edit().putBoolean("blocking", value).apply()
}

/** How the screen is turned, as one of the [Surface] rotations. */
@Suppress("DEPRECATION") // What replaces it needs Android 11.
fun sideOf(context: Context) = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation

/** Android's Do not disturb, while the app is open. Who can still call is up to the phone's own settings. */
object Quiet {
    fun isAllowed(context: Context) = managerOf(context).isNotificationPolicyAccessGranted

    /** Leaves it alone if the user turned it on, and only turns off what it turned on. */
    fun set(context: Context, isWanted: Boolean) {
        val manager = managerOf(context)
        val settings = AppSettings(context)
        if (!manager.isNotificationPolicyAccessGranted) {
            settings.isBlocking = false // Android turned it off with the permission.
            return
        }
        try {
            if (isWanted && !settings.isBlocking && manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
                settings.isBlocking = true
                manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            } else if (!isWanted && settings.isBlocking) {
                manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                settings.isBlocking = false
            }
        } catch (e: SecurityException) {
            Log.w("Padoru", "can't change Do not disturb", e)
        }
    }

    private fun managerOf(context: Context) = context.getSystemService(NotificationManager::class.java)
}
