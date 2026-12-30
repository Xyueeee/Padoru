package com.padoru.core

import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class BluetoothPauseTest {

    private val pause = BluetoothPause()

    @Test
    fun `pauses once something has been in front for a while`() {
        assertFalse(pause.update(isInFront = false, isConnected = true, nowMs = 1000))
        assertFalse(pause.update(isInFront = false, isConnected = true, nowMs = 1199))
        assertTrue(pause.update(isInFront = false, isConnected = true, nowMs = 1200))
        assertTrue(pause.isPaused)
    }

    @Test
    fun `resumes as soon as the app is in front, and only says so once`() {
        pause.update(isInFront = false, isConnected = true, nowMs = 0)
        pause.update(isInFront = false, isConnected = true, nowMs = 500)
        assertFalse(pause.update(isInFront = false, isConnected = false, nowMs = 600))
        assertTrue(pause.isPaused)
        assertTrue(pause.update(isInFront = true, isConnected = false, nowMs = 700))
        assertFalse(pause.isPaused)
        assertFalse(pause.update(isInFront = true, isConnected = true, nowMs = 800))
    }

    @Test
    fun `a short loss of focus doesn't count`() {
        pause.update(isInFront = false, isConnected = true, nowMs = 0)
        pause.update(isInFront = true, isConnected = true, nowMs = 100)
        assertFalse(pause.update(isInFront = false, isConnected = true, nowMs = 250))
    }

    /** Android then shows a window of its own for a moment, while Bluetooth may be all that keeps a game going. */
    @Test
    fun `a cable that just changed doesn't count, but what stays in front does`() {
        for (ms in 0L..3_000L step 100) assertFalse(pause.update(isInFront = false, isConnected = true, nowMs = ms, isCableNew = true))
        assertFalse(pause.update(isInFront = false, isConnected = true, nowMs = 3_100))
        assertTrue(pause.update(isInFront = false, isConnected = true, nowMs = 3_300))
    }

    @Test
    fun `never pauses while pairing`() {
        for (ms in 0L..60_000L step 100) assertFalse(pause.update(isInFront = false, isConnected = false, nowMs = ms))
    }
}
