package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyCheckTest {
    private val check = KeyCheck()

    @Test
    fun `a late answer for the connection before doesn't count`() {
        repeat(2) { check.heardStrange() }
        assertFalse(check.isWrong)
        assertTrue(check.saysKey(hasKey = true, mayPair = true))
    }

    @Test
    fun `asks for a new code once the user picked the PC again`() {
        repeat(3) { check.heardStrange() }
        assertTrue(check.isWrong)
        assertFalse(check.saysKey(hasKey = true, mayPair = true))
    }

    @Test
    fun `never asks by itself, as the answers can be faked`() {
        repeat(100) { check.heardStrange() }
        assertTrue(check.saysKey(hasKey = true, mayPair = false))
    }

    @Test
    fun `pairing goes on after leaving the app, also before the code was there`() {
        assertTrue(KeyCheck.mayGoOn(mayPair = true, hasCode = false, hasKey = false))
        assertTrue(KeyCheck.mayGoOn(mayPair = true, hasCode = true, hasKey = true))
    }

    @Test
    fun `leaving the app never lets a saved key be replaced, or pairs by itself`() {
        assertFalse(KeyCheck.mayGoOn(mayPair = true, hasCode = false, hasKey = true))
        assertFalse(KeyCheck.mayGoOn(mayPair = false, hasCode = false, hasKey = false))
    }

    @Test
    fun `starts over with a new connection`() {
        repeat(3) { check.heardStrange() }
        check.reset()
        assertFalse(check.isWrong)
        assertEquals(listOf(true, false), listOf(true, false).map { check.saysKey(it, mayPair = true) })
    }

    @Test
    fun `an answer only counts once this attempt asked for it`() {
        val check = KeyCheck()
        assertFalse(check.mayAnswer)
        check.asked()
        assertTrue(check.mayAnswer)
        check.reset() // A new attempt, while an answer to the last one can still be on its way.
        assertFalse(check.mayAnswer)
        check.asked()
        assertTrue(check.mayAnswer)
    }

    @Test
    fun `what was found out before the user tried again doesn't count`() {
        val tries = Tries()
        val first = tries.current
        assertTrue(tries.isCurrent(first))
        val second = tries.next()
        assertFalse(tries.isCurrent(first))
        assertTrue(tries.isCurrent(second))
    }
}
