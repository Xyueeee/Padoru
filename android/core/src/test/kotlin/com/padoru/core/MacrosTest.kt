package com.padoru.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MacrosTest {
    @get:Rule val temporary = TemporaryFolder()
    private val folder by lazy { File(temporary.root, "macros") }
    private var ids = 0
    private var failed = 0
    private fun open() = Macros(folder, { it.run() }, { "m${ids++}" }, { failed++ })
    private val blocks = listOf(Block.Hold(Action.Press(Button.A), 50))
    private fun Macros.add(name: String, blocks: List<Block>) = new(name, blocks)?.let(::save)

    @Test fun `they're still there after the app was closed`() {
        val macros = open()
        assertEquals(emptyList<Macro>(), macros.all)
        val one = macros.add("Macro 1", blocks)!!
        macros.save(one.copy(blocks = blocks + Block.Wait(50)))
        assertEquals(2, open().all.single().blocks.size)
        assertEquals(mapOf(one.id to macros.all.single()), macros.byId)
        macros.delete(one.id)
        assertNull(macros.find(one.id))
        assertEquals(emptyList<Macro>(), open().all)
    }

    @Test fun `new ones are numbered, and no two have the same name`() {
        val macros = open()
        repeat(3) { macros.add("Macro 1", blocks) }
        assertEquals(listOf("Macro 1", "Macro 2", "Macro 3"), macros.all.map { it.name })
        macros.save(macros.all[2], "Jump")
        macros.add("Jump", blocks)
        assertEquals(listOf("Jump", "Jump 2", "Macro 1", "Macro 2"), macros.all.map { it.name })
        macros.save(macros.all[0], "  ")
        assertEquals("Jump", macros.all[0].name)
    }

    @Test fun `there's a limit, a damaged one is left out, and a full phone is told`() {
        val macros = open()
        repeat(Macros.MOST) { macros.add("M", blocks) }
        assertFalse(macros.canAdd)
        assertNull(macros.add("M", blocks))
        File(folder, "m0.json").writeText("{")
        assertEquals(Macros.MOST - 1, open().all.size)
        folder.deleteRecursively()
        folder.writeText("not a folder")
        macros.save(macros.find("m1")!!, "Other")
        assertEquals(1, failed)
    }

    @Test fun `changes only count once they're saved, and survive until then`() {
        val macros = open()
        val saved = macros.add("Jump", blocks)!!
        val changed = saved.copy(name = "High jump", blocks = blocks + Block.Wait(50))
        macros.keep(changed)
        assertEquals("the layouts still play the saved one", saved, macros.byId[saved.id])
        val later = open()
        assertEquals(saved, later.find(saved.id))
        assertEquals(changed, later.draftOf(saved.id))
        later.save(later.draftOf(saved.id)!!)
        assertEquals(changed, open().all.single())
        assertNull(open().draftOf(saved.id))
    }

    @Test fun `changes can be given up`() {
        val macros = open()
        val saved = macros.add("Jump", blocks)!!
        macros.keep(saved.copy(blocks = blocks + blocks))
        macros.drop(saved.id)
        assertNull(open().draftOf(saved.id))
        macros.keep(saved.copy(blocks = blocks + blocks))
        macros.keep(saved)
        assertNull("nothing is left to save after undoing it all", macros.draftOf(saved.id))
        macros.keep(saved.copy(blocks = blocks + blocks))
        macros.delete(saved.id)
        assertEquals(emptyList<Macro>(), open().unsaved)
    }

    @Test fun `a new one is only added with saving`() {
        val macros = open()
        val new = macros.new("Macro 1")!!
        macros.keep(new)
        assertEquals("there's nothing in it yet", emptyList<Macro>(), macros.unsaved)
        macros.keep(new.copy(blocks = blocks))
        assertEquals(emptyList<Macro>(), macros.all)
        assertEquals(listOf("Macro 1"), open().unsaved.map { it.name })
        assertEquals("Macro 2", macros.new("Macro 1")!!.name)
        macros.save(new.copy(blocks = blocks), "Jump")
        assertEquals(listOf("Jump"), open().all.map { it.name })
        assertEquals(emptyList<Macro>(), open().unsaved)
    }

    @Test fun `one that isn't saved yet takes room too`() {
        val macros = open()
        repeat(Macros.MOST - 1) { macros.add("M", blocks) }
        val last = macros.new("Last", blocks)!!
        macros.keep(last)
        assertFalse(macros.canAdd)
        assertFalse(macros.hasRoomFor(listOf(macro("a", "A", 60))))
        assertEquals("Last", macros.save(last).name)
    }

    private fun macro(id: String, name: String, ms: Int) = Macro(id, name, listOf(Block.Hold(Action.Press(Button.A), ms)))

    @Test fun `those from a file never replace one that's here`() {
        val macros = open()
        macros.save(macro("same", "Jump", 50))
        macros.save(macro("x", "Turn", 70))
        val ids = macros.adopt(listOf(macro("same", "Jump", 60), macro("new", "New", 80), macro("y", "Theirs", 70)))
        assertEquals("one that does the same isn't added again", "x", ids["y"])
        assertEquals("new", ids["new"])
        assertEquals("m0", ids["same"])
        assertEquals(listOf("Jump" to 50, "Jump 2" to 60, "New" to 80, "Turn" to 70), open().all.map { it.name to it.lengthMs })
        assertEquals("the same file again", ids, macros.adopt(listOf(macro("same", "Jump", 60), macro("new", "New", 80), macro("y", "Theirs", 70))))
        assertEquals(4, macros.all.size)
    }

    @Test fun `those from a file never replace what isn't saved yet`() {
        val macros = open()
        val draft = macros.new("Mine", blocks)!!.also(macros::keep)
        val ids = macros.adopt(listOf(macro(draft.id, "Theirs", 70)))
        assertEquals(listOf(draft), macros.unsaved)
        assertEquals(listOf(ids[draft.id] to "Theirs"), macros.all.map { it.id to it.name })
    }

    @Test fun `a recording is the same as in its file, which is less exact`() {
        val macros = open()
        val recorded = macros.add("Turn", listOf(Block.Hold(Action.Stick(left = true), 100, listOf(Point(0, 0.1234567f, 0.5f)))))!!
        assertEquals(mapOf(recorded.id to recorded.id), macros.adopt(listOf(MacroFile.read(MacroFile.write(recorded))!!)))
        assertEquals(1, macros.all.size)
    }

    @Test fun `whether there's room for them`() {
        val macros = open()
        repeat(Macros.MOST - 1) { macros.add("M", blocks) }
        assertEquals(true, macros.hasRoomFor(listOf(macro("a", "A", 60), macro("b", "B", 50))))
        assertEquals(false, macros.hasRoomFor(listOf(macro("a", "A", 60), macro("b", "B", 70))))
    }

    @Test fun `a layout is only the same if its macros are too`() {
        val macros = open()
        val layout = Presets.of(Preset.RACING).copy(id = "l", starts = listOf(Start(setOf(Action.Press(Button.A), Action.Press(Button.B)), "same", Run.ONCE)))
        val file = LayoutFile.Content(layout, listOf(macro("same", "Jump", 50)))
        assertEquals("not here yet", false, file.isSame(layout, macros))
        macros.adopt(file.macros)
        assertEquals(true, file.isSame(layout, macros))
        macros.save(macro("same", "Jump", 51))
        assertEquals("changed here", false, file.isSame(layout, macros))
        val own = file.layoutWith(macros.adopt(file.macros))
        assertEquals(listOf("m0"), own.starts.map { it.macro })
        assertEquals("under another id", true, file.isSame(own, macros))
    }
}
