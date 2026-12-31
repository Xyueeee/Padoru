package com.padoru.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** As in the PC app. */
class SearchTest {
    private fun finds(text: String) = Search.finds(text, "Cable", "MIDI doesn't connect", "Plug it back in, then choose File transfer.")

    @Test fun `nothing searched for finds everything`() {
        assertTrue(finds(""))
        assertTrue(finds("  "))
    }

    @Test fun `all words, in any order and any part`() {
        assertTrue(finds("midi"))
        assertTrue(finds("file CABLE"))
        assertTrue("also only the start of a word", finds("conn trans"))
        assertFalse(finds("midi zebra"))
    }

    @Test fun `apostrophes as phones type them`() = assertTrue(finds("doesn’t"))
}
