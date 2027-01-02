package com.padoru.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executor

/** The user's macros. Every layout can use them. What's changed in the editor only counts once it's saved. Files are written by [disk], as with [Profiles]. */
class Macros(private val folder: File, private val disk: Executor, private val newId: () -> String, private val onFailed: () -> Unit) {
    /** By name. */
    var all: List<Macro> = allWith(SAVED)
        private set
    private val drafts = allWith(DRAFT).associateBy { it.id }.toMutableMap()

    /** New ones that weren't saved yet when the app was closed. */
    val unsaved get() = drafts.values.filter { find(it.id) == null }.sortedWith(ORDER)
    private val count get() = all.size + unsaved.size

    val byId get() = all.associateBy { it.id }
    val canAdd get() = count < MOST

    fun find(id: String?) = all.find { it.id == id }

    fun draftOf(id: String) = drafts[id]

    /** Only becomes one of [all] with [save]. Null if there's no room. */
    fun new(name: String, blocks: List<Block> = emptyList()): Macro? = if (canAdd) Macro(newId(), "", blocks).named(name, all + unsaved) else null

    /** The user is done with it. Returns it with the name that it got. */
    fun save(macro: Macro, name: String = macro.name): Macro {
        val new = macro.named(name)
        all = (all.filter { it.id != new.id } + new).sortedWith(ORDER)
        drafts -= new.id
        write {
            writeWhole(fileOf(new.id), MacroFile.write(new))
            Files.deleteIfExists(fileOf(new.id, DRAFT).toPath()) // Only now, or a full phone would lose both.
        }
        return new
    }

    /** What the user changed so far. */
    fun keep(draft: Macro) {
        val saved = find(draft.id)
        if (if (saved == null) draft.blocks.isEmpty() else draft == saved) return drop(draft.id)
        if (drafts.put(draft.id, draft) != draft) write { writeWhole(fileOf(draft.id, DRAFT), MacroFile.write(draft)) }
    }

    fun drop(id: String) {
        if (drafts.remove(id) != null) write { Files.deleteIfExists(fileOf(id, DRAFT).toPath()) }
    }

    /** Whether those of [new] that aren't here yet still fit. */
    fun hasRoomFor(new: List<Macro>) = new.size - known(new).size <= MOST - count

    /** The id here of each of [new] that is here already, by the id in the file. */
    fun known(new: List<Macro>): Map<String, String> = new.mapNotNull { macro -> same(macro)?.let { macro.id to it.id } }.toMap()

    /** Adds what came with a layout from a file, except for what's here already. Returns the id that each one has here. */
    fun adopt(new: List<Macro>): Map<String, String> = new.associate { macro ->
        val here = same(macro) ?: macro.copy(id = if (find(macro.id) == null && draftOf(macro.id) == null) macro.id else newId()).let(::save)
        macro.id to here.id
    }

    /** One that does the same, if there is any. */
    private fun same(macro: Macro): Macro? {
        val blocks = contentOf(macro)
        return all.filter { it.blocks.size == macro.blocks.size && contentOf(it) == blocks }.let { found -> found.find { it.id == macro.id } ?: found.firstOrNull() }
    }

    /** As in its file, which is less exact than a new recording. */
    private fun contentOf(macro: Macro) = MacroFile.write(macro.copy(id = "", name = ""))

    fun delete(id: String) {
        if (find(id) == null) return
        drop(id)
        all = all.filter { it.id != id }
        write { Files.deleteIfExists(fileOf(id).toPath()) }
    }

    private fun Macro.named(name: String, others: List<Macro> = all) = copy(name = freeName(cleanName(name, this.name), others.filter { it.id != id }.map { it.name }))

    private fun fileOf(id: String, kind: String = SAVED) = File(folder, "$id.$kind")

    private fun allWith(kind: String) = folder.listFiles().orEmpty().filter { it.extension == kind }.mapNotNull(::read).sortedWith(ORDER)

    private fun read(file: File) = try { MacroFile.read(file.readText())?.takeIf { it.id == file.nameWithoutExtension } } catch (_: IOException) { null }

    private fun write(what: () -> Unit) = disk.execute {
        try {
            what()
        } catch (_: IOException) {
            onFailed()
        }
    }

    companion object {
        const val MOST = 50
        private const val SAVED = "json"
        private const val DRAFT = "draft"
        private val ORDER = compareBy<Macro>({ it.name.lowercase() }, { it.id })
    }
}
