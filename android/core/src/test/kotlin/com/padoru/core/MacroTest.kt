package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroTest {
    private val a = Action.Press(Button.A)
    private val b = Action.Press(Button.B)
    private val lt = Action.Trigger(left = true)
    private val stick = Action.Stick(left = true)

    private fun macro(vararg steps: Step) = Macro("m", "Macro", blocksOf(steps.toList()))

    @Test fun `it has what's held at each moment`() {
        val macro = macro(Step(a, 0, 100), Step(b, 50, 100), Step(Action.Arrow(Dpad.DOWN), 150, 50), Step(lt, 150, 50))
        assertEquals(200, macro.lengthMs)
        assertEquals(setOf(Button.A), macro.at(0).buttons)
        assertEquals(setOf(Button.A, Button.B), macro.at(50).buttons)
        assertEquals("ends exactly then", setOf(Button.B), macro.at(100).buttons)
        assertEquals(GamepadState(dpad = Dpad.DOWN, leftTrigger = 1f), macro.at(150))
        assertEquals(GamepadState(), macro.at(200))
    }

    @Test fun `it tells when something changes next`() {
        val macro = macro(Step(a, 0, 100), Step(b, 50, 100))
        assertEquals(listOf(50, 100, 150, null), generateSequence(0) { macro.next(it) }.toList().drop(1) + null)
    }

    @Test fun `a stick jumps or glides to each point`() {
        val macro = macro(Step(stick, 100, 200, listOf(Point(0, 0f, 1f), Point(100, 1f, 0f, glides = true), Point(150, -1f, 0f))))
        assertEquals(GamepadState(leftY = 1f), macro.at(100))
        assertEquals(GamepadState(leftX = 0.5f, leftY = 0.5f), macro.at(150))
        assertEquals(GamepadState(leftX = 1f), macro.at(200))
        assertEquals(GamepadState(leftX = 1f), macro.at(249))
        assertEquals(GamepadState(leftX = -1f), macro.at(299))
        assertTrue("often enough while it glides", macro.next(110)!! - 110 <= 16)
        assertEquals("and not otherwise", 250, macro.next(200))
    }

    @Test fun `a trigger goes as far as its points say`() {
        assertEquals(0.25f, macro(Step(lt, 0, 100, listOf(Point(0, 0.25f)))).at(10).leftTrigger)
    }

    /** What the recorder heard, and what comes out of it again. */
    private fun record(vararg states: Pair<Long, GamepadState>) = MacroRecorder().run {
        for ((at, state) in states) add(state, at)
        stop(states.last().first)
    }

    @Test fun `playing gives what was recorded, within 16 ms`() {
        val states = (0..40).map { i ->
            1000L + i * 7 to GamepadState(if (i % 10 < 5) setOf(Button.A) else setOf(Button.B), if (i in 8..20) Dpad.DOWN_RIGHT else Dpad.NEUTRAL, leftX = i / 40f, rightTrigger = if (i > 30) (i - 30) / 10f else 0f)
        } + (1290L to GamepadState())
        val macro = macro(*record(*states.toTypedArray()).toTypedArray())
        assertEquals(290, macro.lengthMs)
        for ((at, state) in states.dropLast(1)) {
            val played = macro.at((at - 1000).toInt())
            assertEquals("$at", state.buttons to state.dpad, played.buttons to played.dpad)
            assertTrue(listOf(0, 7, 14, 16).any { back -> states.filter { it.first <= at - back }.any { kotlin.math.abs(it.second.leftX - played.leftX) < 0.051f } })
            assertTrue(kotlin.math.abs(state.leftX - played.leftX) < 0.051f && kotlin.math.abs(state.rightTrigger - played.rightTrigger) < 0.21f)
        }
    }

    @Test fun `the time starts with the first press, and only what changed is kept`() {
        val steps = record(0L to GamepadState(), 5000L to GamepadState(setOf(Button.A)), 5050L to GamepadState(), 5150L to GamepadState(setOf(Button.A)), 5200L to GamepadState(), 9000L to GamepadState())
        assertEquals("a double press keeps its gap, and nothing waits at the end", listOf(Step(a, 0, 50), Step(a, 150, 50)), steps)
        val still = (0..100).map { it * 10L to GamepadState(leftX = 1f) } + (1010L to GamepadState())
        assertEquals(listOf(Step(stick, 0, 1010, listOf(Point(0, 1f, 0f)))), record(*still.toTypedArray()))
        assertEquals("a full press needs no points", emptyList<Point>(), record(0L to GamepadState(leftTrigger = 1f), 90L to GamepadState()).single().points)
    }

    @Test fun `recording ends by itself after a minute, or when there's enough`() {
        val recorder = MacroRecorder()
        recorder.add(GamepadState(setOf(Button.A)), 100)
        assertEquals(false, recorder.isFull(60_000))
        assertTrue(recorder.isFull(60_100))
        assertEquals("what's still held ends there", 60_000, recorder.stop(70_000).single().lengthMs)
        val busy = MacroRecorder()
        for (i in 0 until 2 * Macro.MOST_BLOCKS) busy.add(if (i % 2 == 0) GamepadState(setOf(Button.A)) else GamepadState(), i * 10L)
        assertTrue(busy.isFull(0))
        assertTrue(blocksOf(busy.stop(50_000)).size in Macro.MOST_BLOCKS - 4..Macro.MOST_BLOCKS)
        val rest = MacroRecorder(longestMs = 500, most = 20)
        rest.add(GamepadState(setOf(Button.A)), 0)
        assertTrue("only what still has room", rest.isFull(500))
    }

    @Test fun `nothing pressed is nothing recorded`() = assertEquals(emptyList<Step>(), record(0L to GamepadState(), 500L to GamepadState()))

    @Test fun `it's the same after saving`() {
        val own = Macro("m1", "Combo", listOf(Block.Hold(a, 50), Block.Wait(20), Block.Press(Action.Arrow(Dpad.LEFT)), Block.Hold(lt, 70, listOf(Point(0, 0.5f))), Block.Release(Action.Arrow(Dpad.LEFT)), Block.Press(stick, listOf(Point(0, 0.25f, -1f), Point(100, 0f, 1f, glides = true)))))
        val text = MacroFile.write(own)
        assertEquals(own, MacroFile.read(text))
        for ((what, with) in listOf("\"version\":1" to "\"version\":2", "\"LEFT\"" to "\"DPAD\"", "\"LEFT\"" to "\"TURBO\"", "\"ms\":70" to "\"ms\":0", "\"ms\":20" to "\"ms\":-1", "\"ms\":70" to "\"ms\":90000", "-1" to "-2", "\"m1\"" to "\"../m\"", "\"HOLD\"" to "\"OTHER\"")) {
            assertTrue(what, what in text)
            assertNull("$what to $with", MacroFile.read(text.replace(what, with)))
        }
        assertNull(MacroFile.read("{"))
    }

    @Test fun `the longest recording opens, and a file with far more places doesn't`() {
        val recorder = MacroRecorder()
        for (ms in 0L..Macro.LONGEST_MS) recorder.add(GamepadState(leftX = if (ms % 2 == 0L) 0.5f else -0.5f), ms)
        val longest = Macro("m", "Stick", blocksOf(recorder.stop(Macro.LONGEST_MS.toLong())))
        assertEquals(longest, MacroFile.read(MacroFile.write(longest)))
        val many = Macro("m", "Stick", listOf(Block.Hold(stick, 50, List(Macro.MOST_POINTS + 1) { Point(0, 0f) })))
        assertNull(MacroFile.read(MacroFile.write(many)))
    }

    @Test fun `extra keys can be recorded`() {
        val recorder = MacroRecorder()
        recorder.add(GamepadState(), 0, extras = setOf(2))
        recorder.add(GamepadState(), 80)
        assertEquals(listOf(Step(Action.Extra(2), 0, 80)), recorder.stop(100))
    }
}
