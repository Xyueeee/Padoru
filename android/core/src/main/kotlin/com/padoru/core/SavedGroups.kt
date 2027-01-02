package com.padoru.core

import java.io.IOException
import java.util.concurrent.Executor

/** The groups that the user saved to add them to any layout. Each is kept as a [Profile] with only its buttons. See [Editor.part]. */
class SavedGroups(private val store: ProfileStore, private val disk: Executor, private val newId: () -> String, private val onFailed: () -> Unit) {
    /** By name. */
    var all: List<Profile> = store.saved()
        private set
    val canAdd get() = all.size < MOST

    fun find(id: String?) = all.find { it.id == id }

    /** Returns it as it was saved, as its name may have got a number. Null if there's no room. */
    fun save(part: Profile, name: String): Profile? = if (canAdd) part.copy(id = newId()).named(name).also(::put) else null

    fun rename(id: String, name: String) {
        val before = find(id) ?: return
        before.named(name).let { if (it != before) put(it) }
    }

    fun delete(id: String) {
        if (find(id) == null) return
        all = all.filter { it.id != id }
        write { store.delete(id) }
    }

    /** The list only shows names, so no two are the same. */
    private fun Profile.named(name: String) = copy(name = freeName(cleanName(name, this.name), all.filter { it.id != id }.map { it.name }))

    private fun put(group: Profile) {
        all = (all.filter { it.id != group.id } + group).sortedWith(Profiles.ORDER)
        write { store.save(group) }
    }

    private fun write(what: () -> Unit) = disk.execute {
        try {
            what()
        } catch (_: IOException) {
            onFailed()
        }
    }

    companion object {
        const val MOST = 30
    }
}
