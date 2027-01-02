package com.padoru.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfilesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val folder by lazy { File(temporary.root, "profiles") }
    private val waiting = ArrayDeque<Runnable>()
    private var chosen: String? = null
    private var failures = 0
    private var ids = 0

    /** As after the app was closed. What was still to be written is written first. */
    private fun open(): Profiles {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        return Profiles(ProfileStore(folder), chosen, { waiting += it }, { "id${ids++}" }, { chosen = it }, { failures++ })
    }

    private fun moved(profile: Profile) = profile.copy(items = profile.items.drop(1)).withGroupNames()

    @Test fun `a new phone has standard, and nothing is written`() {
        val all = open()
        assertEquals(Presets.STANDARD, all.current)
        assertEquals(listOf(Presets.STANDARD), all.all)
        assertNull(all.drafts.firstOrNull())
        assertFalse("the last one", all.canDelete)
        open()
        assertFalse(folder.exists())
    }

    @Test fun `one from a preset is separate, used once it's saved, and standard stays as it was`() {
        val before = open()
        val new = before.new(Preset.FIGHTING, "Fighting")
        assertEquals("only once it's saved", listOf(Presets.STANDARD), before.all)
        before.save(moved(new))
        val all = open()
        assertEquals(moved(new), all.current)
        assertEquals(listOf("Fighting", "Standard"), all.all.map { it.name })
        assertEquals(Presets.STANDARD, all.all.last())
        all.choose("standard")
        assertEquals("standard", open().current.id)
    }

    @Test fun `a duplicate has nothing to do with the first one any more`() {
        val all = open()
        val copy = all.duplicate("standard", "Standard")!!
        assertNotEquals("standard", copy.id)
        all.save(moved(copy))
        assertEquals("names can be the same", listOf("Standard", "Standard"), all.all.map { it.name })
        all.delete("standard")
        assertEquals(listOf(moved(copy)), open().all)
    }

    @Test fun `a new one gets the name that was typed, or keeps the template's`() {
        val all = open()
        all.save(all.new(Preset.RETRO, "Retro"), "  For the train ")
        assertEquals("For the train", all.current.name)
        all.save(all.new(Preset.RETRO, "Retro"), "  ")
        assertEquals("Retro", all.current.name)
        all.save(all.new(Preset.EMPTY, "Empty"), "x".repeat(99))
        assertEquals(Profiles.LONGEST, all.current.name.length)
        assertEquals("also one without buttons", emptyList<Item>(), open().current.items)
    }

    @Test fun `changing one that isn't used doesn't use it`() {
        val all = open()
        all.save(all.new(Preset.TABLET, "Tablet"))
        all.save(moved(Presets.STANDARD))
        assertEquals("Tablet", all.current.name)
        assertEquals(moved(Presets.STANDARD), open().all.find { it.id == "standard" })
    }

    @Test fun `up to 20, then one has to go first`() {
        val all = open()
        repeat(Profiles.MOST - 1) { all.save(all.new(Preset.FIGHTING, "Fighting")) }
        assertEquals(20, all.all.size)
        assertFalse(all.canAdd)
        assertNull(all.duplicate("standard", "x"))
        all.save(moved(all.current))
        assertEquals("one that's there can still be changed", 20, all.all.size)
        all.save(Presets.STANDARD.copy(id = "late"))
        assertEquals(20, all.all.size)
        all.delete("id3")
        assertTrue(all.canAdd)
        assertEquals(19, open().all.size)
    }

    @Test fun `a name can be anything but empty or endless`() {
        val all = open()
        all.rename("standard", "  ")
        assertEquals("Standard", all.current.name)
        all.rename("standard", " Mine ")
        assertEquals("Mine", all.current.name)
        all.rename("standard", "x".repeat(500))
        assertEquals(Profiles.LONGEST, all.current.name.length)
        assertEquals(all.current, open().current)
    }

    @Test fun `standard can be deleted too, but not the last one`() {
        val all = open()
        all.delete("standard")
        assertEquals(listOf(Presets.STANDARD), all.all)
        all.save(all.new(Preset.FIGHTING, "Fighting"))
        all.choose("standard")
        all.delete("standard")
        assertEquals("another one is used", "Fighting", all.current.name)
        assertFalse(all.canDelete)
        val again = open()
        assertEquals("it doesn't come back", listOf("Fighting"), again.all.map { it.name })
        assertEquals("Fighting", again.current.name)
        assertEquals(1, folder.list()!!.size)
    }

    @Test fun `what was being edited is offered again after the app was closed, also if it's new`() {
        val first = open()
        val new = moved(first.new(Preset.FIGHTING, "Fighting"))
        first.keep(new)
        val all = open()
        assertEquals(new, all.drafts.firstOrNull())
        assertEquals("not saved by that", 1, all.all.size)
        all.save(new)
        assertNull(all.drafts.firstOrNull())
        assertNull(open().drafts.firstOrNull())
        open().keep(moved(Presets.STANDARD))
        assertEquals(moved(Presets.STANDARD), open().drafts.firstOrNull())
        open().drop("standard")
        assertNull(open().drafts.firstOrNull())
        val other = open().run { new(Preset.TABLET, "Tablet").also(::keep) }
        open().drop(other.id)
        open()
        assertFalse("nothing is left of a new one", File(folder, other.id).exists())
    }

    @Test fun `a draft of a deleted one goes too`() {
        val all = open()
        all.save(all.new(Preset.FIGHTING, "Fighting"))
        all.keep(moved(all.current))
        all.delete(all.current.id)
        assertNull(all.drafts.firstOrNull())
        assertNull(open().drafts.firstOrNull())
    }

    @Test fun `a full phone is noticed, and what was made is still used`() {
        folder.writeText("no folder can be made here")
        val all = open()
        all.save(moved(all.current))
        assertEquals(moved(Presets.STANDARD), all.current)
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        assertEquals(1, failures)
    }

    @Test fun `one from a file is added, and the one in use stays`() {
        val all = open()
        val other = Presets.of(Preset.RACING).copy(id = "other", name = "Racing")
        assertEquals(other, all.add(other, isCopy = false))
        assertEquals("standard", all.current.id)
        val after = open()
        assertEquals(listOf(other, Presets.STANDARD), after.all)
        assertEquals("standard", after.current.id)
    }

    @Test fun `one that's there already is replaced, or both are kept`() {
        val all = open()
        val mine = Presets.of(Preset.RACING).copy(id = "same", name = "Racing")
        all.save(mine)
        all.keep(moved(mine))
        val theirs = moved(moved(mine))
        val copy = all.add(theirs, isCopy = true)!!
        assertEquals("Racing 2", copy.name)
        assertNotEquals("same", copy.id)
        assertEquals("the first one stays as it was", mine, all.find("same"))
        assertEquals(moved(mine), all.draftOf("same"))
        all.add(theirs, isCopy = false)
        val after = open()
        assertEquals("also the one in use", theirs, after.current)
        assertNull("the changes were to the old one", after.draftOf("same"))
        assertEquals(3, after.all.size)
    }

    @Test fun `none is added when there's no room, but one can still be replaced`() {
        val all = open()
        repeat(Profiles.MOST - 1) { all.save(all.new(Preset.RACING, "R")) }
        assertNull(all.add(Presets.STANDARD.copy(id = "more"), isCopy = false))
        assertNull(all.add(Presets.STANDARD, isCopy = true))
        assertEquals(moved(Presets.STANDARD), all.add(moved(Presets.STANDARD), isCopy = false))
        assertEquals(Profiles.MOST, open().all.size)
    }
}
