package com.padoru.controller

import android.content.Context
import com.padoru.core.Page

/** The settings that belong to the app rather than to a profile. */
class SettingsPage(private val context: Context, private val host: Host) {
    interface Host {
        fun open(page: Page)

        /** Call this after another theme was chosen. */
        fun showTheme()

        /** Call this after something else was. */
        fun applySettings()

        /** Where the user lets an app block notifications. */
        fun openQuietSettings()
    }

    private val settings = AppSettings(context)

    fun rows(): List<Row> {
        val isAllowed = Quiet.isAllowed(context)
        val isQuiet = settings.isQuiet && isAllowed
        return listOf(
            Row("theme", text(R.string.theme), text(Theme.of(context).title), R.drawable.ic_look, end = End.ARROW).onTap { host.open(Page.THEME) },
            Row("playing", text(R.string.while_open), isHeader = true),
            switch(R.string.quiet, R.string.quiet_detail, R.drawable.ic_quiet, isQuiet, if (settings.isQuiet && !isAllowed) text(R.string.quiet_ask) else null) {
                settings.isQuiet = !isQuiet
                if (!isQuiet && !isAllowed) host.openQuietSettings()
            },
            switch(R.string.stay_on, R.string.stay_on_detail, R.drawable.ic_screen, settings.staysOn) { settings.staysOn = !settings.staysOn },
            switch(R.string.fixed_side, R.string.fixed_side_detail, R.drawable.ic_lock, settings.side != null) { settings.side = if (settings.side == null) sideOf(context) else null },
        )
    }

    private fun switch(name: Int, detail: Int, icon: Int, isOn: Boolean, status: String? = null, change: () -> Unit) =
        Row(name, text(name), text(detail), icon, end = if (isOn) End.ON else End.OFF, status = status).onTap {
            change()
            host.applySettings()
        }

    fun themes(): List<Row> {
        val current = Theme.of(context)
        return Theme.entries.map { theme ->
            Row(theme, text(theme.title), end = if (theme == current) End.CHOSEN else End.NOT_CHOSEN).onTap {
                if (theme != Theme.of(context)) {
                    theme.save(context)
                    host.showTheme()
                }
            }
        }
    }

    private fun text(id: Int) = context.getString(id)
}
