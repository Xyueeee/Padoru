package com.padoru.controller

import android.content.Context
import com.padoru.core.Macro
import com.padoru.core.Macros

/** The user's macros in the menu, one row for each. What starts them belongs to each layout. */
class MacrosPage(private val context: Context, private val macros: Macros, private val onOpen: (String?) -> Unit) {
    fun rows(): List<Row> {
        val add = Row(
            "new", context.getString(R.string.new_macro), if (macros.canAdd) null else context.getString(R.string.macros_full, Macros.MOST),
            R.drawable.ic_add, isDim = !macros.canAdd, end = if (macros.canAdd) End.ARROW else End.NONE,
        )
        fun row(macro: Macro, detail: String) = Row(macro.id, macro.name, detail, R.drawable.ic_macro, end = End.ARROW, isName = true).onTap { onOpen(macro.id) }
        return macros.unsaved.map { row(it, context.getString(R.string.unsaved_new)) } +
            macros.all.map { row(it, if (macros.draftOf(it.id) == null) lengthOf(context, it) else context.getString(R.string.unsaved)) } +
            (if (macros.canAdd) add.onTap { onOpen(null) } else add) +
            Row("about", context.getString(R.string.macros_about), isNote = true) + Row("rules", context.getString(R.string.macro_rules), isNote = true)
    }
}

/** How many blocks, and how long all of it takes. */
fun lengthOf(context: Context, macro: Macro): String = context.resources.getQuantityString(R.plurals.macro_length, macro.blocks.size, macro.blocks.size, seconds(macro.lengthMs))
