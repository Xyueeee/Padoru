package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputEngineTest {
    private val a = Action.Press(Button.A)
    private val b = Action.Press(Button.B)
    private val rt = Action.Trigger(left = false)
    private val engine = InputEngine()
    private val nothing = GamepadState()

    private fun held(vararg actions: Action, turbo: Map<Action, Int> = emptyMap(), extras: Set<Int> = emptySet()) =
        Touched(actions.fold(nothing) { state, it -> state.with(it) }, turbo, extras)

    /** When each change came out until [end], with a timer that's always [late]. */
    private fun run(end: Long, late: Long = 0): List<Pair<Long, GamepadState>> {
        val changes = mutableListOf<Pair<Long, GamepadState>>()
        while (true) {
            val now = (engine.nextMs() ?: break) + late
            if (now >= end) break
            changes += now to engine.tick(now)
        }
        return changes
    }

    @Test fun `without turbo and extra keys, everything goes straight through`() {
        val touched = Touched(GamepadState(setOf(Button.A, Button.GUIDE), Dpad.UP_LEFT, 0.1f, -0.2f, 0.3f, 1f, 0.4f, 1f))
        assertEquals(touched.state, engine.touch(touched, 5))
        assertNull(engine.nextMs())
        assertEquals(nothing, engine.touch(Touched(), 6))
        assertNull(engine.nextMs())
    }

    @Test fun `turbo presses at once and then as often as it should`() {
        for (rate in Turbo.RATES) for (late in listOf(0L, 3L)) {
            assertEquals(setOf(Button.A), engine.touch(held(a, turbo = mapOf(a to rate)), 1000).buttons)
            val changes = run(11_000, late)
            val presses = 1 + changes.count { Button.A in it.second.buttons }
            assertTrue("$rate a second, $late ms late: $presses in 10 s", presses in (if (late == 0L) rate * 10 - 2 else rate * 9)..rate * 10 + 1)
            val times = listOf(1000L) + changes.map { it.first }
            assertTrue("long enough for a game", times.zipWithNext { one, next -> next - one }.all { it >= 33 })
            engine.stop()
        }
    }

    @Test fun `after a long delay, it doesn't hurry to catch up`() {
        engine.touch(held(a, turbo = mapOf(a to 5)), 0)
        engine.tick(2000)
        assertTrue(engine.nextMs()!! >= 2033)
        assertTrue(run(3000).size <= 11)
    }

    @Test fun `letting go ends it, but never cuts a press short`() {
        engine.touch(held(a, turbo = mapOf(a to 10)), 0)
        assertEquals("too short so far", setOf(Button.A), engine.touch(Touched(), 10).buttons)
        assertEquals(33L, engine.nextMs())
        assertEquals(nothing, engine.tick(33))
        assertNull(engine.nextMs())
        engine.touch(held(a, turbo = mapOf(a to 10)), 100)
        assertEquals("long enough", nothing, engine.touch(Touched(), 140))
        engine.touch(held(a, turbo = mapOf(a to 10)), 200)
        engine.tick(250)
        assertEquals("in between", nothing, engine.touch(Touched(), 260))
        assertNull(engine.nextMs())
    }

    @Test fun `each button has its own turbo, and the others stay held`() {
        val state = engine.touch(held(a, b, rt, turbo = mapOf(a to 5, rt to 10)), 0)
        assertEquals(1f, state.rightTrigger)
        assertEquals(nothing.copy(buttons = setOf(Button.A, Button.B)), engine.tick(50))
        assertEquals(GamepadState(setOf(Button.B), rightTrigger = 1f), engine.tick(100))
    }

    @Test fun `a linear trigger is pulled as far as it is`() {
        val half = Touched(GamepadState(rightTrigger = 0.5f), mapOf(rt to 10))
        assertEquals(0.5f, engine.touch(half, 0).rightTrigger)
        assertEquals(0.7f, engine.touch(half.copy(state = GamepadState(rightTrigger = 0.7f)), 10).rightTrigger)
        assertEquals("until it was long enough", 0.7f, engine.touch(Touched(), 20).rightTrigger)
        assertEquals(0f, engine.tick(33).rightTrigger)
    }

    private fun layout(hasButton: Boolean = false) = Presets.of(Preset.EMPTY).copy(items = if (hasButton) listOf(Presets.usual(Action.Turbo)) else emptyList())

    /** A, a gap and then B with half of LT. */
    private val combo = Macro("combo", "Combo", blocksOf(listOf(Step(a, 0, 100), Step(b, 150, 50), Step(Action.Trigger(left = true), 150, 50, listOf(Point(0, 0.5f))))))
    private val last = GamepadState(setOf(Button.B), leftTrigger = 0.5f)
    private val m1 = Touched(extras = setOf(1))

    private fun use(run: Run, by: Set<Action> = setOf(Action.Extra(1)), profile: Profile = layout()) = engine.use(profile.copy(starts = listOf(Start(by, "combo", run))), mapOf("combo" to combo))

    @Test fun `with a turbo button, turbo is only on between its taps`() {
        engine.use(layout(hasButton = true))
        val fast = held(a, b, turbo = mapOf(a to 10))
        engine.touch(fast, 0)
        assertNull("not yet", engine.nextMs())
        engine.touch(fast.copy(isTurbo = true), 10)
        assertTrue(engine.isTurboOn)
        engine.touch(fast, 20)
        assertTrue("stays on", engine.isTurboOn)
        assertEquals(setOf(Button.B), engine.tick(60).buttons)
        assertEquals("off while they're held", setOf(Button.A, Button.B), engine.touch(fast.copy(isTurbo = true), 100).buttons)
        assertFalse(engine.isTurboOn)
        assertNull(engine.nextMs())
    }

    @Test fun `stop lets go of everything at once, whatever was going on`() {
        use(Run.ONCE, profile = layout(hasButton = true))
        for (touched in listOf(held(b), held(a, turbo = mapOf(a to 10)).copy(isTurbo = true), m1, held(a))) {
            engine.touch(touched, 0)
            assertEquals(nothing, engine.stop())
            assertNull(engine.nextMs())
            assertEquals(nothing, engine.tick(50))
            engine.touch(touched, 100)
            engine.touch(Touched(), 105)
            assertEquals(nothing, engine.stop())
            assertEquals(nothing, engine.tick(110))
        }
    }

    @Test fun `another layout starts with turbo off, and the same one stays as it is`() {
        val one = layout(hasButton = true)
        engine.use(one)
        engine.touch(Touched(isTurbo = true), 0)
        engine.use(one)
        assertTrue(engine.isTurboOn)
        engine.use(one.copy(id = "other"))
        assertFalse(engine.isTurboOn)
    }

    @Test fun `turbo is felt at each press after the first, only where that's wanted`() {
        engine.use(layout())
        val fast = held(a, turbo = mapOf(a to 10))
        engine.touch(fast.copy(feels = mapOf(a to Strength.LIGHT)), 0)
        assertEquals("the finger itself was felt already", Strength.OFF, engine.takeFelt())
        engine.tick(50)
        assertEquals("not when it lets go", Strength.OFF, engine.takeFelt())
        engine.tick(100)
        assertEquals(Strength.LIGHT, engine.takeFelt())
        assertEquals("once each", Strength.OFF, engine.takeFelt())
        engine.touch(fast, 110)
        engine.tick(150)
        engine.tick(200)
        assertEquals("not wanted", Strength.OFF, engine.takeFelt())
    }

    @Test fun `what's lit goes on and off with turbo, or stays if the layout says so`() {
        for (blinks in listOf(true, false)) {
            engine.use(layout().copy(blinks = blinks))
            engine.touch(held(a, rt, turbo = mapOf(a to 10, rt to 10)), 0)
            fun lit() = (Button.A in engine.lit.buttons) to engine.lit.rightTrigger
            assertEquals((true to 1f), lit())
            assertEquals("the PC gets the same", nothing, engine.tick(50))
            assertEquals(if (blinks) (false to 0f) else (true to 1f), lit())
            engine.tick(100)
            assertEquals((true to 1f), lit())
            engine.stop()
            assertEquals((false to 0f), lit())
        }
    }

    @Test fun `directions, sticks and menu buttons can have turbo too`() {
        val back = Action.Press(Button.BACK)
        val stick = Action.Stick(left = true)
        for ((action, state) in listOf(back to nothing.with(back), stick to GamepadState(leftX = 0.3f, leftY = -0.8f), Action.Arrow(Dpad.UP) to GamepadState(dpad = Dpad.UP))) {
            val touched = Touched(state, turbo = mapOf(action to 10))
            assertEquals(state, engine.touch(touched, 0))
            assertEquals(nothing, engine.tick(50))
            assertEquals(state, engine.tick(100))
            assertEquals("never cut short", state, engine.touch(Touched(), 110))
            assertEquals(nothing, engine.tick(133))
        }
        assertEquals("the other stick stays", GamepadState(rightX = 1f), GamepadState(leftX = 1f, rightX = 1f).let { engine.touch(Touched(it, turbo = mapOf(stick to 10)), 200); engine.tick(250) })
    }

    @Test fun `two directions stay together, and another one starts at once`() {
        fun to(way: Dpad) = Touched(GamepadState(dpad = way), turbo = way.arrows.associate { Action.Arrow(it) to 10 })
        engine.touch(to(Dpad.UP), 0)
        engine.touch(to(Dpad.UP_RIGHT), 20)
        assertEquals(Dpad.NEUTRAL, engine.tick(50).dpad)
        assertEquals(Dpad.UP_RIGHT, engine.tick(100).dpad)
        assertEquals("without what was before", Dpad.LEFT, engine.touch(to(Dpad.LEFT), 110).dpad)
    }

    @Test fun `what always has turbo doesn't wait for the turbo button, and the rest does`() {
        val (x, y) = listOf(Action.Press(Button.X), Action.Press(Button.Y))
        engine.use(Presets.STANDARD.let { it.copy(items = it.items + Presets.usual(Action.Turbo)) })
        val both = Touched(nothing.with(x).with(y), turbo = mapOf(x to 10, y to 10), always = setOf(x))
        engine.touch(both, 0)
        assertEquals(setOf(Button.Y), engine.tick(50).buttons)
        engine.touch(both.copy(isTurbo = true), 100)
        assertEquals("now Y too", emptySet<Button>(), engine.tick(160).buttons)
    }

    @Test fun `once plays it to its end, whatever the key does`() {
        use(Run.ONCE)
        assertEquals(setOf(Button.A), engine.touch(m1, 1000).buttons)
        assertEquals(setOf(1), engine.litExtras)
        engine.touch(Touched(), 1010)
        assertEquals("pressing it again changes nothing", setOf(Button.A), engine.touch(m1, 1050).buttons)
        engine.touch(Touched(), 1060)
        assertEquals("still lit", setOf(1), engine.litExtras)
        assertEquals(listOf(1100L to nothing, 1150L to last, 1200L to nothing), run(3000))
        assertNull(engine.nextMs())
        assertEquals(emptySet<Int>(), engine.litExtras)
    }

    @Test fun `while it's held, it starts over, and letting go ends it in the middle`() {
        use(Run.WHILE_HELD)
        engine.touch(m1, 0)
        val changes = run(400).filter { it.second != nothing }
        assertEquals("with a gap that games notice", listOf(150L to last, 233L to held(a).state, 383L to last), changes)
        assertEquals(nothing, engine.touch(Touched(), 400))
        assertNull(engine.nextMs())
        engine.touch(m1, 500)
        assertEquals("a short tap still presses something", setOf(Button.A), engine.touch(Touched(), 505).buttons)
        assertEquals(listOf(533L to nothing), run(2000))
    }

    @Test fun `until it's pressed again, it goes on by itself`() {
        use(Run.UNTIL_PRESSED_AGAIN)
        engine.touch(m1, 0)
        engine.touch(Touched(), 20)
        assertTrue(run(5000).size > 20)
        engine.touch(m1, 5000)
        engine.touch(Touched(), 5001)
        run(6000)
        assertNull(engine.nextMs())
        assertEquals(nothing, engine.tick(6000))
    }

    @Test fun `the player's buttons come on top, and the player's stick wins`() {
        val stick = Macro("combo", "Stick", blocksOf(listOf(Step(Action.Stick(left = true), 0, 200, listOf(Point(0, 1f, 0f))))))
        engine.use(layout().copy(starts = listOf(Start(setOf(Action.Extra(1)), "combo", Run.ONCE))), mapOf("combo" to stick))
        assertEquals(GamepadState(setOf(Button.B), leftX = 1f), engine.touch(m1.copy(state = held(b).state), 0))
        assertEquals(-0.5f, engine.touch(m1.copy(state = GamepadState(leftX = -0.5f)), 10).leftX)
        assertEquals(1f, engine.touch(m1, 20).leftX)
    }

    @Test fun `a combination starts it without its buttons`() {
        use(Run.ONCE, setOf(b, rt))
        assertEquals("waits", nothing, engine.touch(held(b), 0))
        assertEquals("but is lit at once", setOf(Button.B), engine.lit.buttons)
        assertEquals(setOf(Button.A), engine.touch(held(b, rt), 20).buttons)
        assertEquals(setOf(Button.A), engine.touch(Touched(), 30).buttons)
        assertEquals(listOf(120L to nothing, 170L to last, 220L to nothing), run(1000))
        engine.touch(held(b), 2000)
        assertEquals(listOf(2050L to held(b).state), run(3000))
    }

    @Test fun `one that's off starts nothing, and its buttons don't wait`() {
        engine.use(layout().copy(starts = listOf(Start(setOf(b, rt), "combo", isOn = false), Start(setOf(Action.Extra(1)), "combo", isOn = false))), mapOf("combo" to Macro("combo", "A", blocksOf(listOf(Step(a, 0, 200))))))
        assertEquals(held(b, rt).state, engine.touch(held(b, rt), 0))
        engine.touch(m1, 10)
        assertNull(engine.running)
    }

    @Test fun `a combination while it's held ends with either of them`() {
        use(Run.WHILE_HELD, setOf(b, rt))
        engine.touch(held(b, rt), 0)
        run(300)
        assertEquals(nothing, engine.touch(held(b), 300))
        assertEquals(emptyList<Any>(), run(1000))
    }

    @Test fun `a deleted macro does nothing, and its buttons are as fast as all others`() {
        engine.use(layout().copy(starts = listOf(Start(setOf(Action.Extra(1)), "gone", Run.ONCE), Start(setOf(a, b), "gone", Run.ONCE))), emptyMap())
        assertEquals(nothing, engine.touch(m1, 0))
        assertNull(engine.nextMs())
        assertEquals(setOf(Button.A), engine.touch(held(a), 10).buttons)
    }

    private fun key(number: Int) = Action.Extra(number)
    private fun keys(vararg of: Pair<Run, List<Block>>) = engine.use(
        layout().copy(starts = of.mapIndexed { i, it -> Start(setOf(key(i + 1)), "${i + 1}", it.first) }),
        of.withIndex().associate { (i, it) -> "${i + 1}" to Macro("${i + 1}", "M", it.second) },
    )

    private fun changes(end: Long) = run(end).let { all -> all.filterIndexed { i, it -> i == 0 || all[i - 1].second != it.second } }

    private fun tap(number: Int, now: Long) {
        engine.touch(Touched(extras = setOf(number)), now)
        engine.touch(Touched(), now + 5)
    }

    @Test fun `a macro can press a key that starts another one`() {
        keys(Run.ONCE to listOf(Block.Hold(a, 50), Block.Hold(key(2), 50)), Run.ONCE to listOf(Block.Hold(b, 100)))
        tap(1, 0)
        assertEquals(listOf(50L to held(b).state, 150L to nothing), changes(1000))
        assertNull(engine.nextMs())
    }

    @Test fun `the key it presses is lit`() {
        keys(Run.ONCE to listOf(Block.Hold(key(2), 50)))
        tap(1, 0)
        assertEquals("also if that starts nothing", setOf(1, 2), engine.litExtras)
    }

    @Test fun `one that presses its own key starts over until the player presses it`() {
        keys(Run.ONCE to listOf(Block.Hold(a, 50), Block.Hold(key(1), 50)))
        tap(1, 0)
        assertEquals(listOf(50L to nothing, 133L to held(a).state, 183L to nothing, 266L to held(a).state), changes(270))
        tap(1, 280)
        assertNull("and not once more", engine.nextMs())
        assertEquals(nothing, engine.tick(1000))
    }

    @Test fun `two that start each other go on until the player presses either key`() {
        for (stops in 1..2) {
            keys(Run.ONCE to listOf(Block.Hold(a, 50), Block.Hold(key(2), 50)), Run.ONCE to listOf(Block.Hold(b, 100), Block.Hold(key(1), 50)))
            tap(1, 0)
            assertTrue(run(5000).size > 20)
            tap(stops, 5000)
            assertNull(engine.nextMs())
            engine.stop()
        }
    }

    @Test fun `while it's held also counts for a macro that holds it`() {
        keys(Run.ONCE to listOf(Block.Hold(key(2), 100)), Run.WHILE_HELD to listOf(Block.Hold(b, 1000)))
        tap(1, 0)
        assertEquals(listOf(100L to nothing), run(1000))
        assertNull(engine.nextMs())
    }

    @Test fun `it says which macro goes on`() {
        keys(Run.ONCE to listOf(Block.Hold(a, 300)), Run.ONCE to listOf(Block.Hold(key(1), 50), Block.Wait(500)), Run.ONCE to listOf(Block.Hold(a, 600), Block.Hold(key(3), 50)))
        assertNull(engine.running)
        tap(1, 0)
        assertEquals("at once", "1", engine.running?.id)
        run(1000)
        assertNull(engine.running)
        tap(2, 2000)
        assertEquals("what the player started, not what that one starts", "2", engine.running?.id)
        run(4000)
        assertNull(engine.running)
        tap(3, 4000)
        run(20_000)
        assertEquals("3", engine.running?.id)
        engine.stop()
        assertNull(engine.running)
    }

    @Test fun `macros can be stopped alone, and don't come back by themselves`() {
        keys(Run.UNTIL_PRESSED_AGAIN to listOf(Block.Hold(b, 100)), Run.WHILE_HELD to listOf(Block.Hold(b, 100)))
        val stick = GamepadState(leftX = 1f)
        tap(1, 0)
        engine.touch(Touched(stick, extras = setOf(2)), 50)
        assertEquals("the finger stays", stick, engine.stopMacros(60))
        assertNull(engine.running)
        assertNull(engine.nextMs())
        assertEquals(stick, engine.tick(1000))
        engine.touch(Touched(stick), 1100)
        assertEquals("the next press starts it again", setOf(Button.B), engine.touch(Touched(stick, extras = setOf(2)), 1200).buttons)
    }

    @Test fun `a knot of keys at the same moment doesn't hang`() {
        fun all(vararg of: Int) = of.map { Block.Press(key(it)) } + Block.Wait(50)
        keys(Run.UNTIL_PRESSED_AGAIN to all(2, 3), Run.UNTIL_PRESSED_AGAIN to all(3, 4), Run.UNTIL_PRESSED_AGAIN to all(4, 1), Run.UNTIL_PRESSED_AGAIN to all(3, 2, 1))
        tap(1, 0)
        for (now in 10L..3000L) engine.tick(now)
        engine.stop()
        assertNull(engine.nextMs())
    }
}
