package com.padoru.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavedGroupsTest {
    @get:Rule val temporary = TemporaryFolder()
    private val folder by lazy { File(temporary.root, "groups") }
    private var ids = 0
    private fun open() = SavedGroups(ProfileStore(folder), { it.run() }, { "g${ids++}" }, {})
    private val part = Presets.STANDARD.copy(items = Presets.STANDARD.items.take(2)).withGroupNames()

    @Test fun `nothing at first, and what's saved is still there after the app was closed`() {
        assertEquals(emptyList<Profile>(), open().all)
        val saved = open().run { save(part, " Left ") }
        assertEquals("Left", saved?.name)
        assertEquals(listOf(saved), open().all)
        assertEquals(part.items, open().all.single().items)
    }

    @Test fun `each has a name of its own`() {
        val groups = open()
        repeat(3) { groups.save(part, "Left") }
        assertEquals(listOf("Left", "Left 2", "Left 3"), groups.all.map { it.name })
        groups.rename(groups.all.last().id, "left")
        assertEquals("the number shows which", listOf("Left", "Left 2", "left 3"), groups.all.map { it.name })
        groups.rename(groups.all.first().id, "Left")
        assertEquals("its own name isn't taken", "Left", groups.all.first().name)
        groups.rename(groups.all.first().id, " ")
        assertEquals("Left", groups.all.first().name)
    }

    @Test fun `a deleted one is gone, and there's a limit`() {
        val groups = open()
        repeat(SavedGroups.MOST) { groups.save(part, "G") }
        assertFalse(groups.canAdd)
        assertEquals(null, groups.save(part, "G"))
        groups.delete(groups.all.first().id)
        assertTrue(groups.canAdd)
        assertEquals(SavedGroups.MOST - 1, open().all.size)
    }
}
