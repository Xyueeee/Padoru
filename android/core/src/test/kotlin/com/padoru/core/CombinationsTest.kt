package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CombinationsTest {
    private val a = Action.Press(Button.A)
    private val b = Action.Press(Button.B)
    private val x = Action.Press(Button.X)
    private val lt = Action.Trigger(left = true)
    private val ab = setOf<Action>(a, b)

    private fun held(vararg all: Action) = all.fold(GamepadState()) { state, it -> state.with(it) }

    @Test fun `both at the same time start it, and the game gets neither`() {
        val combinations = Combinations(listOf(ab))
        assertEquals(GamepadState(), combinations.touch(held(a), 0))
        assertEquals(50L, combinations.nextMs)
        assertEquals(GamepadState(), combinations.touch(held(a, b), 30))
        assertEquals(listOf(ab), combinations.takeStarted())
        assertEquals("once", emptyList<Set<Action>>(), combinations.takeStarted())
        assertNull(combinations.nextMs)
        assertEquals("as long as they're held", GamepadState(), combinations.touch(held(a, b), 500))
        assertEquals("also the one that's left", GamepadState(), combinations.touch(held(b), 510))
        assertEquals(GamepadState(), combinations.touch(held(), 520))
    }

    @Test fun `one can be held first, which the game keeps, and then the other starts it every time`() {
        val combinations = Combinations(listOf(ab))
        combinations.touch(held(a), 0)
        assertEquals(held(a), combinations.touch(held(a), 50))
        assertEquals("only the new one is kept from the game", held(a), combinations.touch(held(a, b), 900))
        assertEquals(listOf(ab), combinations.takeStarted())
        assertEquals(true, combinations.isHeld(ab))
        assertEquals(held(a), combinations.touch(held(a), 950))
        assertEquals(false, combinations.isHeld(ab))
        combinations.touch(held(a, b), 1000)
        assertEquals(listOf(ab), combinations.takeStarted())
        combinations.touch(held(b), 1100)
        assertEquals("the one that was held is gone", false, combinations.isHeld(ab))
    }

    @Test fun `alone, a button comes through after the wait, and the others at once`() {
        val combinations = Combinations(listOf(ab), setOf(ab))
        assertEquals(held(x), combinations.touch(held(a, x), 0))
        assertEquals(held(a, x), combinations.touch(held(a, x), 50))
        assertEquals("too late", held(a, x), combinations.touch(held(a, b, x), 60))
        assertEquals(held(a, b, x), combinations.touch(held(a, b, x), 110))
        assertEquals(emptyList<Set<Action>>(), combinations.takeStarted())
    }

    @Test fun `a short tap isn't lost`() {
        val combinations = Combinations(listOf(ab, setOf(a, lt)))
        combinations.touch(held(a), 0)
        assertEquals(held(a), combinations.touch(held(), 20))
        assertEquals(53L, combinations.nextMs)
        assertEquals(held(), combinations.touch(held(), 53))
        combinations.touch(GamepadState(leftTrigger = 0.4f), 100)
        assertEquals("as far as it was pulled", 0.4f, combinations.touch(held(), 120).leftTrigger)
    }

    @Test fun `the larger one wins if it comes in time`() {
        val abx = ab + x
        val combinations = Combinations(listOf(ab, abx))
        combinations.touch(held(a), 0)
        combinations.touch(held(a, b), 10)
        assertEquals("maybe more to come", emptyList<Set<Action>>(), combinations.takeStarted())
        combinations.touch(held(a, b, x), 20)
        assertEquals(listOf(abx), combinations.takeStarted())
        combinations.touch(held(), 30)
        combinations.touch(held(a, b), 100)
        combinations.touch(held(a, b), 150)
        assertEquals(listOf(ab), combinations.takeStarted())
        combinations.touch(held(), 200)
        combinations.touch(held(a, b), 300)
        assertEquals("let go of before that", GamepadState(), combinations.touch(held(a), 310))
        assertEquals(listOf(ab), combinations.takeStarted())
    }

    @Test fun `directions of the D-pad count one by one`() {
        val down = Action.Arrow(Dpad.DOWN)
        val combinations = Combinations(listOf(setOf(down, a)))
        assertEquals(GamepadState(dpad = Dpad.RIGHT), combinations.touch(GamepadState(setOf(Button.A), Dpad.DOWN_RIGHT), 0))
        assertEquals(listOf(setOf(down, a)), combinations.takeStarted())
    }

    @Test fun `without any, everything goes straight through`() {
        val combinations = Combinations(emptyList())
        assertEquals(held(a, b), combinations.touch(held(a, b), 0))
        assertNull(combinations.nextMs)
    }
}
