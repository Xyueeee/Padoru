package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlocksTest {
    private val a = Action.Press(Button.A)
    private val b = Action.Press(Button.B)
    private val stick = Action.Stick(left = true)
    private val up = listOf(Point(0, 0f, -1f))

    private fun macro(vararg blocks: Block) = Macro("m", "Macro", blocks.toList())

    @Test fun `blocks run one after the other, and what's pressed stays until it's released`() {
        val macro = macro(Block.Hold(a, 50), Block.Wait(100), Block.Press(a), Block.Press(b), Block.Wait(40), Block.Release(a), Block.Wait(10), Block.Release(b))
        assertEquals(listOf(Step(a, 0, 50), Step(a, 150, 40), Step(b, 150, 50)), macro.steps)
        assertEquals(200, macro.lengthMs)
        assertEquals(listOf(0, 50, 150, 150, 150, 190, 190, 200), macro.startsMs)
    }

    @Test fun `a stick moves while buttons are pressed`() {
        assertEquals(listOf(Step(stick, 0, 50, up), Step(a, 0, 50)), macro(Block.Press(stick, up), Block.Hold(a, 50), Block.Release(stick)).steps)
    }

    @Test fun `what's never released ends with the macro, and releasing nothing does nothing`() {
        assertEquals(listOf(Step(a, 0, 80)), macro(Block.Release(b), Block.Press(a), Block.Wait(80)).steps)
        assertEquals("pressed again means let go of before", listOf(Step(a, 0, 25), Step(a, 50, 50)), macro(Block.Press(a), Block.Wait(50), Block.Press(a), Block.Wait(50)).steps)
        assertEquals("no time passes", emptyList<Step>(), macro(Block.Press(a)).steps)
    }

    @Test fun `the same button twice in a row is let go of in between, or a game would see one long press`() {
        val twice = macro(Block.Hold(a, 1000), Block.Hold(a, 1000))
        assertEquals(listOf(Step(a, 0, 967), Step(a, 1000, 1000)), twice.steps)
        assertEquals("but it doesn't take longer", 2000, twice.lengthMs)
        assertEquals("another button doesn't matter", listOf(Step(a, 0, 100), Step(b, 100, 100)), macro(Block.Hold(a, 100), Block.Hold(b, 100)).steps)
        assertEquals("a stick would jump back", 100, macro(Block.Hold(stick, 100, up), Block.Hold(stick, 100, up)).steps.first().lengthMs)
    }

    @Test fun `a wait at the end counts, for macros that repeat`() {
        assertEquals(150, macro(Block.Hold(a, 50), Block.Wait(100)).lengthMs)
    }

    @Test fun `a recording becomes as few blocks as possible`() {
        assertEquals(listOf(Block.Hold(a, 50), Block.Wait(100), Block.Hold(b, 30)), blocksOf(listOf(Step(a, 0, 50), Step(b, 150, 30))))
        assertEquals(
            "overlapping",
            listOf(Block.Press(a), Block.Wait(20), Block.Press(b), Block.Wait(30), Block.Release(a), Block.Wait(10), Block.Release(b)),
            blocksOf(listOf(Step(a, 0, 50), Step(b, 20, 40))),
        )
        assertEquals("one inside of another", listOf(Block.Press(stick, up), Block.Wait(10), Block.Hold(a, 50), Block.Wait(40), Block.Release(stick)), blocksOf(listOf(Step(stick, 0, 100, up), Step(a, 10, 50))))
        assertEquals("one right after the other", listOf(Block.Hold(a, 50), Block.Hold(a, 50)), blocksOf(listOf(Step(a, 0, 50), Step(a, 50, 50))))
    }

    @Test fun `and it still does exactly the same`() {
        val random = java.util.Random(1)
        repeat(300) {
            val recorder = MacroRecorder()
            var now = 0L
            repeat(40) {
                recorder.add(GamepadState(listOf(Button.A, Button.B, Button.X).filter { random.nextBoolean() }.toSet(), leftX = random.nextInt(3) - 1f), now)
                now += 1 + random.nextInt(60)
            }
            val steps = recorder.stop(now)
            val again = Macro("m", "M", blocksOf(steps))
            val before = { ms: Int -> steps.filter { ms in it.startMs until it.endMs }.map { it.control to it.at(ms - it.startMs) }.toSet() }
            for (ms in 0..now.toInt() step 7) assertEquals(before(ms), again.steps.filter { ms in it.startMs until it.endMs }.map { it.control to it.at(ms - it.startMs) }.toSet())
            assertEquals(steps.size, again.steps.size)
        }
    }

    @Test fun `each step knows its blocks`() {
        val macro = macro(Block.Press(a), Block.Hold(b, 50), Block.Release(a))
        assertEquals(listOf(0 to 2, 1 to 1), macro.placed.map { it.from to it.to })
        assertTrue(macro.placed.all { it.step in macro.steps })
    }
}
