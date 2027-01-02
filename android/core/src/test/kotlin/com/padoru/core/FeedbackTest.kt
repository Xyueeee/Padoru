package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The bytes are also in the PC app's FeedbackTests.cs. If they change here, change them there. */
class FeedbackTest {
    @Test fun `reads the player number and both motors`() {
        assertEquals(Feedback(2, 128, 255), Feedback.decode(byteArrayOf(2, -128, -1)))
        assertEquals(Feedback.NONE, Feedback.decode(byteArrayOf(0, 0, 0)))
    }

    @Test fun `ignores what no PC says`() {
        assertNull(Feedback.decode(byteArrayOf(5, 0, 0)))
        assertNull(Feedback.decode(byteArrayOf(-1, 0, 0)))
        assertNull(Feedback.decode(byteArrayOf(1, 0)))
        assertNull(Feedback.decode(byteArrayOf(1, 0, 0, 0)))
    }

    @Test fun `the PC can say that it has no administrator rights`() {
        assertEquals(Feedback(2, 128, 255, lacksAdmin = true), Feedback.decode(byteArrayOf(0x82.toByte(), -128, -1)))
        assertEquals(Feedback(0, 0, 0, lacksAdmin = true), Feedback.decode(byteArrayOf(-128, 0, 0)))
        assertNull(Feedback.decode(byteArrayOf(0x85.toByte(), 0, 0)))
        assertEquals(Feedback(3, 7, 7, lacksAdmin = true), Feedback.decode(0x5b, Feedback(1, 7, 7)))
        assertEquals("and that it has them", Feedback(3, 7, 7), Feedback.decode(0x53, Feedback(3, 7, 7, lacksAdmin = true)))
        assertEquals("vibration doesn't change it", Feedback(3, 254, 254, lacksAdmin = true), Feedback.decode(-1, Feedback(3, 0, 0, lacksAdmin = true)))
    }

    @Test fun `over Bluetooth the player and the vibration come one at a time`() {
        assertEquals(Feedback(3, 7, 7), Feedback.decode(0x53, Feedback(1, 7, 7)))
        assertEquals(Feedback(0, 0, 0), Feedback.decode(0x50, Feedback(1, 0, 0)))
        assertEquals(Feedback(3, 254, 254), Feedback.decode(-1, Feedback(3, 0, 0)))
        assertEquals(Feedback(3, 0, 0), Feedback.decode(-128, Feedback(3, 9, 9)))
    }

    @Test fun `every other Bluetooth byte means what it did in version 1_3`() {
        val others = (0..0x4f) + (0x55..0x57) + (0x5d..0x7f)
        assertEquals(emptyList<Int>(), others.filter { Feedback.decode(it.toByte(), Feedback.NONE) != null })
        // And none of the new ones is something else too.
        val new = (0x50..0x54) + (0x58..0x5c) + (0x80..0xff)
        assertEquals(emptyList<Int>(), new.filter { ModeSync.decode(it.toByte()) != null || ModeSync.movesOf(it.toByte()) != null })
    }

    @Test fun `tells vibration from the player number`() {
        for (byte in 0..255) assertEquals("$byte", byte >= 0x80, Feedback.isRumble(byte.toByte()))
    }
}
