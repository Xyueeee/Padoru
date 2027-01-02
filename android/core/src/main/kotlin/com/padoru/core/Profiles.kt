package com.padoru.core

import java.io.IOException
import java.util.concurrent.Executor

/**
 * The user's layouts, and which one is used. They have nothing to do with each other, and can have the same name. Changes
 * count at once and are written by [disk], as that can take a moment.
 *
 * @param chosen The id that [onChosen] got last.
 * @param onFailed Something couldn't be written, most likely because the phone is full. Called by [disk].
 */
class Profiles(
    private val store: ProfileStore,
    chosen: String?,
    private val disk: Executor,
    private val newId: () -> String,
    private val onChosen: (String) -> Unit,
    private val onFailed: () -> Unit,
) {
    /** By name. Never empty. */
    var all: List<Profile>
        private set
    var current: Profile
        private set
    private val kept: MutableMap<String, Profile>

    init {
        val id = chosen ?: Presets.STANDARD.id
        store.open(id) // Sets it aside if it's damaged.
        all = store.all()
        current = all.find { it.id == id } ?: all.first()
        kept = store.drafts().associateBy { it.id }.toMutableMap()
    }

    /** What wasn't saved yet when the app was closed. Some of them may be new. */
    val drafts: List<Profile> get() = kept.values.sortedWith(ORDER)

    /** There's always one left to play with. */
    val canDelete get() = all.size > 1

    /** Those that weren't saved yet count too, or there'd be no room for them later. */
    val canAdd get() = all.size + kept.keys.count { find(it) == null } < MOST

    fun find(id: String) = all.find { it.id == id }

    fun draftOf(id: String) = kept[id]

    fun choose(id: String) {
        current = find(id) ?: return
        onChosen(id)
    }

    /** Only becomes one of [all] with [save]. */
    fun new(preset: Preset, name: String) = Presets.of(preset).copy(id = newId(), name = name.take(LONGEST))

    /** As [new]. Null if there's no such layout, or no room. */
    fun duplicate(id: String, name: String): Profile? = if (canAdd) find(id)?.copy(id = newId(), name = name.take(LONGEST)) else null

    fun rename(id: String, name: String) {
        val before = find(id) ?: return
        val new = before.copy(name = cleanName(name, before.name))
        if (new == before) return
        put(new)
        write { store.save(new) }
        kept[id]?.let { keep(it.copy(name = new.name)) }
    }

    fun delete(id: String) {
        if (!canDelete || find(id) == null) return
        all = all.filter { it.id != id }
        kept -= id
        if (current.id == id) choose(all.first().id)
        val others = all
        write {
            keepStandard(others)
            store.delete(id)
        }
    }

    /** The user is done with it. A new one is also used from now on. */
    fun save(changed: Profile, name: String = changed.name) {
        val profile = changed.copy(name = cleanName(name, changed.name))
        val isNew = find(profile.id) == null
        if (isNew && all.size >= MOST) return
        saveWhole(profile)
        if (isNew) choose(profile.id)
    }

    /**
     * One from a file. The one in use stays the same.
     *
     * @param isCopy Whether the one that's there already stays too. Otherwise it's replaced, with what wasn't saved of it.
     * @return As it was added. Null if there's no room.
     */
    fun add(layout: Profile, isCopy: Boolean): Profile? {
        val isNew = isCopy || find(layout.id) == null
        if (isNew && !canAdd) return null
        return (if (isCopy) layout.copy(id = newId(), name = freeName(layout.name, all.map { it.name })) else layout).also(::saveWhole)
    }

    private fun saveWhole(profile: Profile) {
        put(profile)
        kept -= profile.id
        val others = all.filter { it.id != profile.id }
        write {
            keepStandard(others)
            store.save(profile)
            store.saveDraft(profile.id, null) // Only now, or a full phone would lose both.
        }
    }

    /** What the user changed so far. */
    fun keep(draft: Profile) {
        if (draft == find(draft.id)) return drop(draft.id)
        if (kept.put(draft.id, draft) != draft) write { store.saveDraft(draft.id, draft) }
    }

    fun drop(id: String) {
        if (kept.remove(id) != null) write { store.saveDraft(id, null) }
    }

    private fun put(profile: Profile) {
        all = (all.filter { it.id != profile.id } + profile).sortedWith(ORDER)
        if (current.id == profile.id) current = profile
    }

    /** It's there without being saved only as long as it's the only one. */
    private fun keepStandard(others: List<Profile>) {
        others.find { it.id == Presets.STANDARD.id && !store.has(it.id) }?.let(store::save)
    }

    private fun write(what: () -> Unit) = disk.execute {
        try {
            what()
        } catch (_: IOException) {
            onFailed()
        }
    }

    companion object {
        /** In letters. */
        const val LONGEST = 30
        const val MOST = 20

        /** By id after that, so that those with the same name don't change places. */
        internal val ORDER = compareBy<Profile>({ it.name.lowercase() }, { it.id })
    }
}
