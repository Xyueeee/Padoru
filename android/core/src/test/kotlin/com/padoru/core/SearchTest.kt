package com.padoru.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** As in the PC app. */
class SearchTest {
    private fun finds(text: String) = Search("Cable MIDI doesn't connect", "Plug it back in, then choose File transfer.").finds(text)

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

    @Test fun `not the middle of a word`() {
        assertFalse(finds("lug"))
        assertFalse(finds("idi"))
    }

    @Test fun `one or two letters only find whole words of an answer`() {
        assertTrue("in the question", finds("co"))
        assertTrue(finds("it"))
        assertFalse(finds("ch"))
        assertTrue(finds("cho"))
    }

    @Test fun `with and without a hyphen or punctuation`() {
        for (text in listOf("wifi", "Wi-Fi", "wi fi", "wifi?")) assertTrue(text, Search("", "Uses Wi-Fi.").finds(text))
    }

    @Test fun `USB also finds WinUSB`() {
        for (text in listOf("usb", "winusb", "WinUSB")) assertTrue(text, Search("How do I set up WinUSB?", "").finds(text))
    }

    @Test fun `apostrophes as phones type them`() = assertTrue(finds("doesn’t"))
}
