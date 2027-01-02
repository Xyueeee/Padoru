package com.padoru.controller

import android.content.Context

/** Whether the app is dark. The names are saved. */
enum class Theme(val title: Int) {
    SYSTEM(R.string.theme_system), DARK(R.string.theme_dark), LIGHT(R.string.theme_light);

    fun save(context: Context) = prefs(context).edit().putString(KEY, name).apply()

    companion object {
        private const val KEY = "look"

        fun of(context: Context) = entries.find { it.name == prefs(context).getString(KEY, null) } ?: SYSTEM

        private fun prefs(context: Context) = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    }
}
