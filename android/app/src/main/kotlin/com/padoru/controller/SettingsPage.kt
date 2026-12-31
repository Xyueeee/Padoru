package com.padoru.controller

import android.content.Context
import com.padoru.core.Page

/** The settings that belong to the app rather than to a profile. */
class SettingsPage(private val context: Context, private val onOpen: (Page) -> Unit, private val onLook: () -> Unit) {
    fun rows() = listOf(
        Row("theme", context.getString(R.string.theme), context.getString(Look.of(context).title), end = End.ARROW).onTap { onOpen(Page.THEME) },
    )

    fun themes(): List<Row> {
        val current = Look.of(context)
        return Look.entries.map { look ->
            Row(look, context.getString(look.title), end = if (look == current) End.CHOSEN else End.NOT_CHOSEN).onTap {
                if (look != Look.of(context)) {
                    look.save(context)
                    onLook()
                }
            }
        }
    }
}
