package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules are also in the PC app's FlashTests.cs. */
class FlashTest {
    /** How long each flash is, or each gap between two, with a picture every [picture] ms. */
    private fun lengths(taps: List<LongRange>, picture: Int, late: Int, isLit: Boolean): List<Long> {
        val flash = Flash()
        val changes = mutableListOf<Long>()
        var was = false
        for (now in 0L..taps.last().last + 1000 step picture.toLong()) {
            val shown = taps.map { it.first + late..it.last + late }
            val lit = flash.update(shown.any { now in it }, shown.count { it.first > now - picture && it.first <= now }, now)
            if (lit != was) changes += now
            was = lit
        }
        return changes.zipWithNext { a, b -> b - a }.filterIndexed { i, _ -> (i % 2 == 0) == isLit }
    }

    private fun taps(count: Int, on: Long, off: Long) = List(count) { (100 + it * (on + off)).let { start -> start until start + on } }

    @Test fun `each tap is lit long enough to see`() {
        assertEquals(listOf(50L), lengths(taps(1, 5, 0), 1, 0, true))
        assertEquals(listOf(60L), lengths(taps(1, 60, 0), 1, 0, true))
        assertEquals(listOf(1000L), lengths(taps(1, 1000, 0), 1, 0, true))
    }

    @Test fun `quick taps are apart, whatever part of a picture they start at`() {
        for (picture in listOf(4, 8, 11, 16)) for (late in 0 until picture) {
            assertEquals("every $picture ms, $late late", 5, lengths(taps(5, 60, 80), picture, late, true).size)
            val gaps = lengths(taps(30, 50, 50), picture, late, false)
            assertTrue("every $picture ms, $late late: $gaps", gaps.size > 20 && gaps.all { it >= 30 })
        }
    }

    @Test fun `two presses in one picture are two flashes`() {
        val flash = Flash()
        assertEquals(listOf(true, false, true, false), listOf(flash.update(false, 2, 100), flash.update(false, 0, 150), flash.update(false, 0, 180), flash.update(false, 0, 230)))
    }

    @Test fun `many at once don't go on for long`() {
        val flash = Flash()
        flash.update(false, 50, 100)
        assertFalse((0..100).map { flash.update(false, 0, 100L + it * 10) }.drop(20).any { it })
    }

    @Test fun `says when there's nothing more to draw`() {
        val flash = Flash()
        assertTrue(flash.isSettled)
        flash.update(true, 1, 100)
        assertTrue("held", flash.isSettled)
        flash.update(false, 0, 110)
        assertFalse("let go of, but still lit", flash.isSettled)
        flash.update(false, 0, 150)
        assertTrue(flash.isSettled)
        flash.update(true, 1, 160)
        assertFalse("pressed, but still dark", flash.isSettled)
        flash.update(true, 0, 180)
        assertTrue(flash.isSettled)
    }
}
