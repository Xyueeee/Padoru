package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroEditorTest {
    private val a = Action.Press(Button.A)
    private val b = Action.Press(Button.B)
    private val stick = Action.Stick(left = false)
    private val editor = MacroEditor(Macro("m", "Macro", emptyList()))
    private val blocks get() = editor.macro.blocks

    @Test fun `new blocks come at the end, or right after the selected one`() {
        editor.add(Block.Hold(a, 100))
        editor.select(null)
        editor.add(Block.Hold(b, 100))
        assertEquals(1, editor.selected)
        editor.select(0)
        editor.add(Block.Wait(50))
        assertEquals(listOf(Block.Hold(a, 100), Block.Wait(50), Block.Hold(b, 100)), blocks)
        assertEquals(1, editor.selected)
    }

    @Test fun `another recording goes anywhere, and what follows moves on`() {
        editor.add(Block.Hold(a, 100))
        editor.add(Block.Hold(b, 100))
        editor.select(0)
        editor.add(listOf(Block.Wait(20), Block.Hold(a, 30)))
        assertEquals(listOf(0, 100, 120, 150), editor.macro.startsMs)
        assertEquals("the first new one", 1, editor.selected)
        editor.undo()
        assertEquals("one step back", 2, blocks.size)
    }

    @Test fun `blocks move up and down, and stay selected`() {
        editor.add(Block.Hold(a, 100))
        editor.add(Block.Wait(50))
        assertTrue(editor.canMove(-1))
        assertFalse(editor.canMove(1))
        editor.move(-1)
        assertEquals(listOf(Block.Wait(50), Block.Hold(a, 100)), blocks)
        assertEquals(0, editor.selected)
        editor.move(-1)
        assertEquals(0, editor.selected)
    }

    @Test fun `copying, removing and changing`() {
        editor.add(Block.Hold(a, 100))
        editor.lasts(20)
        assertEquals("long enough for a game", Block.Hold(a, 33), editor.block)
        editor.duplicate()
        editor.use(b)
        assertEquals(listOf(Block.Hold(a, 33), Block.Hold(b, 33)), blocks)
        editor.use(stick)
        assertEquals("it goes somewhere", 1, editor.points.size)
        editor.use(a)
        assertEquals(Block.Hold(a, 33), editor.block)
        editor.remove()
        assertEquals(1, blocks.size)
        assertNull(editor.block)
        editor.add(Block.Wait(50))
        editor.lasts(0)
        assertEquals("a wait can be shorter", Block.Wait(10), editor.block)
    }

    @Test fun `it knows what's pressed there, and what's missing`() {
        editor.add(Block.Press(a))
        assertEquals(setOf<Action>(a), editor.heldHere)
        assertEquals("the macro ends right away", MacroEditor.Problem.NO_TIME, editor.problem)
        editor.add(Block.Release(a))
        assertNull(editor.problem)
        assertEquals("so does the press", MacroEditor.Problem.NO_TIME, editor.problemOf(0))
        editor.remove()
        editor.select(0)
        editor.add(Block.Wait(50))
        assertEquals(MacroEditor.Problem.NEVER_RELEASED, editor.problemOf(0))
        editor.add(Block.Release(a))
        assertEquals(emptySet<Action>(), editor.heldHere)
        assertNull(editor.problem)
        editor.select(0)
        assertNull(editor.problem)
        editor.select(null)
        editor.add(Block.Release(b))
        assertEquals("nothing to release", MacroEditor.Problem.NEVER_PRESSED, editor.problem)
    }

    @Test fun `positions stay in order and within the block`() {
        editor.add(MacroEditor.hold(stick))
        editor.lasts(300)
        editor.addPoint()
        editor.point(Point(200, 1f, 0f, glides = true))
        assertEquals(1, editor.pointAt)
        editor.point(Point(900, 2f, -3f))
        assertEquals(Point(299, 1f, -1f), editor.points.last())
        editor.lasts(100)
        assertEquals("gone with the time", 1, editor.points.size)
        editor.removePoint()
        assertEquals("the first one stays", 1, editor.points.size)
        editor.point(Point(50, 0f, 1f))
        assertEquals("and is always at the start", Point(0, 0f, 1f), editor.points.first())
    }

    @Test fun `a pressed stick can move until it's released`() {
        editor.add(MacroEditor.press(stick))
        assertFalse(editor.canAddPoint)
        editor.add(Block.Wait(200))
        editor.add(Block.Release(stick))
        editor.select(0)
        assertEquals(200, editor.lengthMs)
        editor.addPoint()
        assertEquals(100, editor.points.last().atMs)
    }

    @Test fun `what's dragged is one step for undo`() {
        editor.add(MacroEditor.hold(stick))
        for (i in 1..9) editor.point(Point(0, i / 10f, 0f), isDragged = true)
        editor.release()
        editor.lasts(400)
        editor.undo()
        assertEquals(0.9f, (blocks.single() as Block.Hold).points.single().x)
        editor.undo()
        editor.undo()
        assertEquals(emptyList<Block>(), blocks)
        assertFalse(editor.canUndo)
    }

    @Test fun `there's a limit in blocks and time`() {
        editor.add(List(Macro.MOST_BLOCKS + 5) { Block.Wait(10) })
        assertEquals("nothing is cut off", 0, blocks.size)
        editor.add(List(Macro.MOST_BLOCKS) { Block.Wait(10) })
        assertEquals(MacroEditor.Limit.BLOCKS, editor.limit)
        editor.lasts(99_999)
        assertEquals(Macro.LONGEST_MS, editor.macro.lengthMs)
    }

    @Test fun `it says when there's no time left, before something wouldn't be added`() {
        editor.add(Block.Hold(a, Macro.LONGEST_MS - 150))
        assertNull(editor.limit)
        assertFalse("too long for what's left", editor.canDuplicate)
        editor.add(MacroEditor.hold(b))
        assertEquals(MacroEditor.Limit.TIME, editor.limit)
        assertFalse(editor.canDuplicate)
        editor.select(0)
        editor.lasts(1000)
        assertNull(editor.limit)
        assertTrue(editor.canDuplicate)
    }

    @Test fun `there's a limit in places too, or the file couldn't be opened`() {
        editor.add(Block.Hold(stick, 50_000, List(Macro.MOST_POINTS) { Point(0, 0f) }))
        assertFalse(editor.canAddPoint)
    }

    @Test fun `a new recording can be undone, and the name stays`() {
        editor.add(Block.Hold(a, 100))
        editor.replace(listOf(Block.Hold(b, 40)))
        editor.rename("Jump")
        assertNull(editor.selected)
        editor.undo()
        assertEquals(Macro("m", "Jump", listOf(Block.Hold(a, 100))), editor.macro)
    }
}
