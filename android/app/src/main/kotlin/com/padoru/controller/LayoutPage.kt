package com.padoru.controller

import android.content.Context
import com.padoru.core.LayoutFile
import com.padoru.core.Macros
import com.padoru.core.Page
import com.padoru.core.Preset
import com.padoru.core.Presets
import com.padoru.core.Profile
import com.padoru.core.Profiles

/** The user's layouts, one row for each, and what can be done with one of them. */
class LayoutPage(private val context: Context, private val profiles: Profiles, private val macros: Macros, private val screen: Screen) {
    interface Screen {
        fun open(page: Page)
        fun back()

        /** One of the user's layouts, with what wasn't saved yet. */
        fun edit(id: String)

        /** One that's only added once it's saved. */
        fun create(profile: Profile)

        /** Another one is used, or it has another name. */
        fun changed()

        /** Draws the page again. */
        fun refresh()

        fun isOpen(page: Page): Boolean

        /** Opens the window to choose a file. Returns false if there's none. Once one is chosen, [opening] is called. */
        fun chooseFile(): Boolean

        /** The same to save one. Then [onExported] is called. */
        fun chooseWhere(name: String): Boolean
    }

    /** The one that [Page.PROFILE] and those behind it are about. */
    var shown = ""

    /** What's in the field for the name. */
    var typed = ""
    val name get() = profiles.find(shown)?.name.orEmpty()

    /** What the last export or import led to, as long as its layout is shown. */
    private var news: Row? = null

    /** What [Page.IMPORT] says. */
    private var problem: String? = null

    /** The file that's being read, or null. */
    private var turn: Any? = null

    /** From a file, while there's another version of it here. */
    private var other: LayoutFile.Content? = null

    fun rows(page: Page): List<Row> {
        if (page == Page.NEW) return presets()
        if (page == Page.IMPORT) return importing()
        val profile = profiles.find(shown)
        if (page == Page.LAYOUT || profile == null) return list()
        return when (page) {
            Page.RENAME -> listOf(Row("save", text(R.string.save_name), icon = R.drawable.ic_check).onTap(::rename))
            Page.DELETE -> listOf(
                Row("sure", context.getString(R.string.delete_sure, profile.name), isNote = true, isText = true),
                Row("delete", text(R.string.delete_layout), icon = R.drawable.ic_delete).onTap {
                    profiles.delete(profile.id)
                    screen.changed()
                    screen.open(Page.LAYOUT)
                },
            )
            else -> one(profile)
        }
    }

    fun rename() {
        profiles.rename(shown, typed)
        screen.changed()
        screen.back()
    }

    private fun list(): List<Row> {
        val unsaved = profiles.drafts.filter { profiles.find(it.id) == null }.map { new ->
            Row(new.id, new.name, text(R.string.unsaved_new), end = End.ARROW, preview = new, isName = true).onTap { screen.edit(new.id) }
        }
        val all = profiles.all.map { profile ->
            val details = listOfNotNull(R.string.layout_used.takeIf { profile.id == profiles.current.id }, R.string.unsaved.takeIf { profiles.draftOf(profile.id) != null })
            Row(profile.id, profile.name, details.joinToString(" ", transform = ::text).ifEmpty { null }, end = End.ARROW, preview = profile, isName = true).onTap {
                news = null
                show(profile.id)
            }
        }
        val fromFile = Row(Page.IMPORT, text(R.string.import_layout), text(R.string.import_detail), R.drawable.ic_import, end = End.ARROW).onTap(::choose)
        val add = Row(
            Page.NEW, text(R.string.new_layout), if (profiles.canAdd) null else context.getString(R.string.new_full, Profiles.MOST),
            R.drawable.ic_add, isDim = !profiles.canAdd, end = if (profiles.canAdd) End.ARROW else End.NONE,
        )
        return unsaved + all + (if (profiles.canAdd) add.onTap { screen.open(Page.NEW) } else add) + fromFile
    }

    private fun one(profile: Profile): List<Row> {
        val isUsed = profile.id == profiles.current.id
        val hasDraft = profiles.draftOf(profile.id) != null
        val copy = Row("copy", text(R.string.duplicate_layout), if (profiles.canAdd) null else context.getString(R.string.new_full, Profiles.MOST), R.drawable.ic_copy, isDim = !profiles.canAdd)
        val delete = Row(
            Page.DELETE, text(R.string.delete_layout), if (profiles.canDelete) null else text(R.string.delete_not),
            R.drawable.ic_delete, isDim = !profiles.canDelete, end = if (profiles.canDelete) End.ARROW else End.NONE,
        )
        return listOfNotNull(
            news,
            if (isUsed) Row("use", text(R.string.layout_used_title), icon = R.drawable.ic_check, iconColor = R.color.text)
            else Row("use", text(R.string.use_layout), icon = R.drawable.ic_check, iconColor = R.color.light_off).onTap {
                profiles.choose(profile.id)
                screen.changed()
            },
            Row("edit", text(if (hasDraft) R.string.edit_on else R.string.edit), if (hasDraft) text(R.string.edit_on_detail) else null, R.drawable.ic_layout, end = End.ARROW).onTap { screen.edit(profile.id) },
            if (hasDraft) Row("discard", text(R.string.discard), text(R.string.discard_detail), R.drawable.ic_undo).onTap {
                profiles.drop(profile.id)
                screen.changed()
            } else null,
            if (profiles.canAdd) copy.onTap { profiles.duplicate(profile.id, context.getString(R.string.copy_of, profile.name))?.let(screen::create) } else copy,
            Row(Page.RENAME, text(R.string.rename), icon = R.drawable.ic_rename, end = End.ARROW).onTap { screen.open(Page.RENAME) },
            Row("export", text(R.string.export_layout), text(if (hasDraft) R.string.export_detail_draft else R.string.export_detail), R.drawable.ic_export, end = End.ARROW).onTap {
                news = null
                if (!screen.chooseWhere(LayoutFile.nameOf(profile))) tell(R.string.no_file_window)
            },
            if (profiles.canDelete) delete.onTap { screen.open(Page.DELETE) } else delete,
        )
    }

    private fun show(id: String) {
        shown = id
        screen.open(Page.LAYOUT) // So that Back leads there, and not to the import.
        screen.open(Page.PROFILE)
    }

    private fun tell(what: Int) {
        news = note(what)
        screen.refresh()
    }

    private fun note(what: Int) = Row("news", text(what), isNote = true, isText = true)

    /** What's in the file of the layout that's shown, or null if it's gone. */
    fun export() = profiles.find(shown)?.let { LayoutFile.write(it, macros.byId) }

    fun onExported(worked: Boolean) = tell(if (worked) R.string.export_done else R.string.export_failed)

    private fun choose() {
        turn = null
        other = null
        problem = null
        if (screen.chooseFile()) return
        problem = text(R.string.no_file_window)
        screen.open(Page.IMPORT)
    }

    /** A file was chosen. Returns what to call with what's in it, or with null if it can't be read. Too late does nothing. */
    fun opening(): (LayoutFile.Result?) -> Unit {
        val own = Any()
        turn = own
        other = null
        problem = null
        screen.open(Page.IMPORT)
        return { file ->
            if (turn === own) {
                turn = null
                if (screen.isOpen(Page.IMPORT)) opened(file)
            }
        }
    }

    private fun opened(file: LayoutFile.Result?) {
        when (file) {
            null -> problem = text(R.string.import_unread)
            LayoutFile.Problem.UNKNOWN -> problem = text(R.string.import_unknown)
            LayoutFile.Problem.NEWER -> problem = text(R.string.import_newer)
            LayoutFile.Problem.TOO_LARGE -> problem = text(R.string.import_large)
            is LayoutFile.Content -> {
                val here = profiles.find(file.layout.id)
                when {
                    !macros.hasRoomFor(file.macros) -> problem = context.getString(R.string.import_macros_full, Macros.MOST)
                    here == null -> add(file, isCopy = false)
                    file.isSame(here, macros) -> {
                        news = note(R.string.import_same)
                        show(here.id)
                    }
                    else -> other = file
                }
            }
        }
        screen.refresh()
    }

    private fun add(file: LayoutFile.Content, isCopy: Boolean) {
        if (!profiles.canAdd && (isCopy || profiles.find(file.layout.id) == null)) {
            problem = context.getString(R.string.new_full, Profiles.MOST)
            return
        }
        other = null
        val before = macros.all.size
        val added = profiles.add(file.layoutWith(macros.adopt(file.macros)), isCopy) ?: return
        val isActive = added.id == profiles.current.id
        news = note(
            if (macros.all.size > before) (if (isActive) R.string.import_done_macros else R.string.import_done_other_macros)
            else if (isActive) R.string.import_done else R.string.import_done_other,
        )
        screen.changed()
        show(added.id)
    }

    private fun importing(): List<Row> {
        val file = other
        val here = file?.let { profiles.find(it.layout.id) }
        if (turn != null) return listOf(note(R.string.import_opening))
        if (file == null || here == null) return listOfNotNull(
            problem?.let { Row("problem", it, isNote = true, isText = true) },
            Row("choose", text(R.string.import_choose), icon = R.drawable.ic_import, end = End.ARROW).onTap(::choose),
        )
        val both = Row(
            "both", text(R.string.import_both), if (profiles.canAdd) text(R.string.import_both_detail) else context.getString(R.string.new_full, Profiles.MOST),
            R.drawable.ic_copy, isDim = !profiles.canAdd,
        )
        return listOf(
            Row("there", context.getString(R.string.import_there, here.name), isNote = true, isText = true),
            if (profiles.canAdd) both.onTap { add(file, isCopy = true) } else both,
            Row("replace", text(R.string.import_replace), text(R.string.import_replace_detail), R.drawable.ic_import).onTap { add(file, isCopy = false) },
        )
    }

    private fun presets() = Preset.entries.map { preset ->
        Row(preset, text(nameOf(preset)), text(detailOf(preset)), end = End.ARROW, preview = Presets.of(preset)).onTap { screen.create(profiles.new(preset, text(nameOf(preset)))) }
    }

    private fun nameOf(preset: Preset) = when (preset) {
        Preset.EMPTY -> R.string.preset_empty
        Preset.STANDARD -> R.string.preset_standard
        Preset.SIDE_BY_SIDE -> R.string.preset_side
        Preset.SHOOTER -> R.string.preset_shooter
        Preset.RACING -> R.string.preset_racing
        Preset.SIX_BUTTONS -> R.string.preset_six
        Preset.RETRO -> R.string.preset_retro
        Preset.CONTROLLER -> R.string.preset_controller
        Preset.FIGHTING -> R.string.preset_fighting
        Preset.LEVERLESS -> R.string.preset_leverless
        Preset.TABLET -> R.string.preset_tablet
    }

    private fun detailOf(preset: Preset) = when (preset) {
        Preset.EMPTY -> R.string.preset_empty_detail
        Preset.STANDARD -> R.string.preset_standard_detail
        Preset.SIDE_BY_SIDE -> R.string.preset_side_detail
        Preset.SHOOTER -> R.string.preset_shooter_detail
        Preset.RACING -> R.string.preset_racing_detail
        Preset.SIX_BUTTONS -> R.string.preset_six_detail
        Preset.RETRO -> R.string.preset_retro_detail
        Preset.CONTROLLER -> R.string.preset_controller_detail
        Preset.FIGHTING -> R.string.preset_fighting_detail
        Preset.LEVERLESS -> R.string.preset_leverless_detail
        Preset.TABLET -> R.string.preset_tablet_detail
    }

    private fun text(id: Int) = context.getString(id)
}
