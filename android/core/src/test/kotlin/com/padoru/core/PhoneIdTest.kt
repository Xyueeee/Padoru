package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneIdTest {
    @Test fun `stays the same after reinstalling`() {
        assertEquals(phoneIdOf("a1b2c3d4e5f60718"), phoneIdOf("a1b2c3d4e5f60718"))
        assertNotEquals(phoneIdOf("a1b2c3d4e5f60718"), phoneIdOf("a1b2c3d4e5f60719"))
    }

    @Test fun `looks like any other id, and doesn't give away Android's`() {
        val id = phoneIdOf("a1b2c3d4e5f60718")!!
        assertEquals(true, Regex("[0-9a-f]{16}").matches(id))
        assertNotEquals("a1b2c3d4e5f60718", id)
    }

    @Test fun `some phones have none, or the same one as many others`() {
        for (bad in listOf(null, "", "  ", "0", "0000000000000000", "9774d56d682e549c", "unknown")) assertNull("$bad", phoneIdOf(bad))
    }
}
