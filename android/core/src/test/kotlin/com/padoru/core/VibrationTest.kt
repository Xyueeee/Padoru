package com.padoru.core

import com.padoru.core.Vibration.Order
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibrationTest {
    private fun vibration(style: RumbleStyle = RumbleStyle.FOLLOW, strength: Strength = Strength.STRONG, hasStrength: Boolean = true) =
        Vibration(hasStrength).apply { rumble = Rumble(style, strength) }

    private fun play(order: Order?) = (order as Order.Play).pattern

    /** The strengths it ends up repeating. */
    private fun going(order: Order?) = play(order).let { it.strengths.drop(it.repeat) }

    @Test fun `mixes both motors into one, and the large one is felt more`() {
        fun mixed(large: Int, small: Int) = vibration().run { hear(large, small, 0); going(next(0)).single() }
        assertEquals(255, mixed(255, 255))
        assertTrue(mixed(255, 0) in 196..212)
        assertTrue(mixed(0, 255) in 76..92)
        assertTrue("the weakest is still something", mixed(1, 0) > 0)
    }

    @Test fun `is weaker if the user wants it`() {
        val all = listOf(Strength.LIGHT, Strength.MEDIUM, Strength.STRONG).map { vibration(strength = it).run { hear(200, 200, 0); going(next(0)).single() } }
        assertEquals(all.sorted().distinct(), all)
    }

    @Test fun `goes on until the game stops it`() {
        val v = vibration()
        v.hear(255, 0, 0)
        assertEquals(0, play(v.next(0)).repeat)
        for (ms in 250L..5000L step 250) {
            v.hear(255, 0, ms)
            assertNull("the same again changes nothing", v.next(ms))
        }
        v.hear(0, 0, 5100)
        assertEquals(Order.Stop, v.next(5100))
        assertNull(v.next(5200))
        assertNull(v.due(5200))
    }

    @Test fun `stops by itself if the PC goes quiet`() {
        for (style in listOf(RumbleStyle.FOLLOW, RumbleStyle.PULSES)) {
            val v = vibration(style)
            v.hear(255, 0, 1000)
            play(v.next(1000))
            assertNull(v.next(1799))
            assertEquals("looks again right then", 1800L, v.due(1100))
            assertEquals(Order.Stop, v.next(1800))
        }
    }

    @Test fun `quick changes are spaced out, and the last one counts`() {
        val v = vibration()
        v.hear(255, 0, 0)
        play(v.next(0))
        for (ms in 1L..30L) {
            v.hear(255 - ms.toInt() * 8, 0, ms)
            assertNull(v.next(ms))
        }
        assertEquals(40L, v.due(30))
        assertTrue(going(v.next(40)).single() in 8..20)
    }

    @Test fun `a press is felt during rumble, and the rumble goes on after it`() {
        for (style in listOf(RumbleStyle.FOLLOW, RumbleStyle.PULSES)) {
            val v = vibration(style)
            v.hear(200, 0, 0)
            val before = going(v.next(0))
            val order = v.press(Strength.STRONG, 100) as Order.Play
            val pattern = order.pattern
            assertEquals("a gap, the press, and a gap", listOf(0, 255, 0), pattern.strengths.take(3))
            assertEquals(3, pattern.repeat)
            assertEquals(before, going(order))
            assertEquals("not one that Android has", Strength.OFF, order.press)
            v.hear(200, 0, 110)
            assertNull(v.next(110))
            assertEquals("still stops by itself", Order.Stop, v.next(910))
        }
    }

    @Test fun `a change during a press waits for its end`() {
        val v = vibration()
        v.hear(200, 0, 0)
        v.next(0)
        v.press(Strength.LIGHT, 100)
        v.hear(50, 0, 105)
        assertNull(v.next(105))
        val due = v.due(105)!!
        assertTrue(due in 110L..170L)
        assertTrue(going(v.next(due)).single() in 32..48)
    }

    @Test fun `a press without rumble is short, and harder ones are longer`() {
        for (hasStrength in listOf(true, false)) {
            val v = vibration(hasStrength = hasStrength)
            val all = listOf(Strength.LIGHT, Strength.MEDIUM, Strength.STRONG).mapIndexed { i, strength -> v.press(strength, i * 1000L) as Order.Play }
            assertEquals(listOf(Strength.LIGHT, Strength.MEDIUM, Strength.STRONG), all.map { it.press })
            assertTrue(all.all { it.pattern.repeat == -1 && it.pattern.timings.single() <= 50 })
            assertEquals(all.map { it.pattern.timings.single() }.sorted().distinct(), all.map { it.pattern.timings.single() })
        }
        assertNull(vibration().press(Strength.OFF, 0))
    }

    @Test fun `rumble that starts during a press comes after it`() {
        val v = vibration()
        v.press(Strength.STRONG, 0)
        v.hear(255, 0, 5)
        assertNull(v.next(5))
        play(v.next(v.due(5)!!))
    }

    @Test fun `pulses beat slower for the large motor`() {
        fun beat(large: Int, small: Int) = vibration(RumbleStyle.PULSES).run { hear(large, small, 0); play(next(0)) }
        val slow = beat(255, 0)
        val fast = beat(0, 255)
        for (beat in listOf(slow, fast)) {
            assertEquals(0, beat.repeat)
            assertEquals("on and off", 0, beat.strengths[1])
            assertTrue(beat.strengths[0] > 0)
        }
        assertTrue(slow.timings.sum() > fast.timings.sum())
    }

    @Test fun `a bump comes once, and again when the game gets stronger or starts anew`() {
        val v = vibration(RumbleStyle.BUMPS)
        v.hear(120, 0, 0)
        assertEquals(-1, play(v.next(0)).repeat)
        for (ms in 250L..2000L step 250) {
            v.hear(120, 0, ms)
            assertNull(v.next(ms))
        }
        v.hear(255, 0, 2100)
        play(v.next(2100))
        v.hear(0, 0, 3000)
        assertNull("it's over by itself", v.next(3000))
        v.hear(120, 0, 3100)
        play(v.next(3100))
    }

    @Test fun `a phone without strength control only has on and off, and leaves out what's hardly there`() {
        val v = vibration(hasStrength = false, strength = Strength.LIGHT)
        v.hear(255, 0, 0)
        assertEquals(listOf(255), going(v.next(0)))
        v.hear(120, 0, 100)
        assertNull("nothing it could change", v.next(100))
        v.hear(10, 0, 200)
        assertEquals(Order.Stop, v.next(200))
    }

    @Test fun `off means off`() {
        val v = vibration(RumbleStyle.OFF)
        v.hear(255, 255, 0)
        assertNull(v.next(0))
        assertNull(v.due(0))
        assertEquals("a press is another setting", Strength.MEDIUM, (v.press(Strength.MEDIUM, 10) as Order.Play).press)
    }

    @Test fun `once stopped, it only starts again when the PC says so`() {
        val v = vibration()
        v.hear(255, 0, 0)
        v.next(0)
        v.stop()
        assertNull(v.next(100))
        assertNull(v.due(100))
        v.hear(255, 0, 250)
        play(v.next(250))
    }
}
