package com.padoru.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val folder by lazy { File(temporary.root, "profiles") }
    private val store by lazy { ProfileStore(folder) }
    private val own = Presets.STANDARD.copy(id = "0123456789abcdef", name = "Mine", items = Presets.STANDARD.items.drop(3)).withGroupNames()

    @Test fun `standard opens on a new phone, without leaving files`() {
        assertEquals(Presets.STANDARD, store.open("standard"))
        assertFalse(folder.exists())
    }

    @Test fun `a saved one opens again, also after the app was closed`() {
        store.save(own)
        assertEquals(own, ProfileStore(folder).open(own.id))
        assertEquals(listOf("profile.json"), File(folder, own.id).list()!!.toList())
    }

    @Test fun `saving again replaces it`() {
        store.save(own)
        store.save(own.copy(name = "New"))
        assertEquals("New", store.open(own.id).name)
    }

    @Test fun `standard can be changed`() {
        store.save(Presets.STANDARD.copy(items = own.items))
        assertEquals(own.items, store.open("standard").items)
    }

    @Test fun `a damaged one is set aside, and standard opens`() {
        store.save(own)
        val file = File(folder, "${own.id}/profile.json")
        file.writeText(file.readText().dropLast(10))
        val damaged = file.readText()
        assertEquals(Presets.STANDARD, store.open(own.id))
        assertFalse(file.exists())
        assertEquals(damaged, File(folder, "${own.id}/damaged.json").readText())
        store.save(own)
        assertEquals(own, store.open(own.id))
    }

    @Test fun `half a file from a crash while saving changes nothing`() {
        store.save(own)
        File(folder, "${own.id}/profile.tmp").writeText("{\"vers")
        assertEquals(own, store.open(own.id))
        store.save(own.copy(name = "New"))
        assertEquals("New", store.open(own.id).name)
    }

    @Test fun `one that belongs to another folder isn't opened`() {
        store.save(own)
        File(folder, own.id).renameTo(File(folder, "fedcba9876543210"))
        assertEquals(Presets.STANDARD, store.open("fedcba9876543210"))
    }

    @Test fun `ids can't lead out of the folder`() {
        File(temporary.root, "profile.json").writeText(ProfileFile.write(own))
        assertEquals(Presets.STANDARD, store.open(".."))
        assertThrows(IllegalArgumentException::class.java) { store.save(own.copy(id = "..")) }
        assertTrue(File(temporary.root, "profile.json").exists())
    }

    @Test fun `saving from several places at once leaves a whole one`() {
        val failed = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val threads = List(4) { n ->
            Thread {
                try {
                    repeat(25) {
                        store.save(own.copy(name = "$n"))
                        assertEquals(own.items, store.open(own.id).items)
                    }
                } catch (e: Throwable) {
                    failed += e
                }
            }
        }
        store
        threads.forEach { it.start() }
        threads.forEach { it.join(20_000) }
        assertEquals(emptyList<Throwable>(), failed.toList())
    }

    @Test fun `lists all that open, by name`() {
        store.save(own)
        store.save(own.copy(id = "b", name = "another"))
        File(folder, "broken").mkdirs()
        File(folder, "broken/profile.json").writeText("x")
        File(folder, "file").writeText("x")
        assertEquals(listOf("another", "Mine"), store.all().map { it.name })
        store.save(Presets.STANDARD.copy(name = "Zero"))
        assertEquals(listOf("another", "Mine", "Zero"), store.all().map { it.name })
    }
}
