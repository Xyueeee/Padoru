package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RedialTest {
    private val redial = Redial()

    private fun fail(): Long? {
        redial.called()
        return redial.failed()
    }

    @Test
    fun `soon at first, then less and less often`() = assertEquals(listOf(1_000L, 3_000L, 6_000L, 12_000L, 20_000L, 20_000L), List(6) { fail() })

    @Test
    fun `a failed call counts once, also if Android says it twice`() {
        assertEquals(1_000L, fail())
        assertNull(redial.failed())
        assertEquals(3_000L, fail())
        assertNull(redial.failed())
        assertNull(redial.failed())
        assertEquals(6_000L, fail())
    }

    @Test
    fun `starts over once it worked or the user picked a PC`() {
        repeat(4) { fail() }
        redial.reset()
        assertNull(redial.failed())
        assertEquals(1_000L, fail())
    }
}
