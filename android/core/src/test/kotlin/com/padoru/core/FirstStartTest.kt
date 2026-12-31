package com.padoru.core

import com.padoru.core.FirstStart.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstStartTest {
    private var now = 0L

    private fun FirstStart.see(vararg pcs: String, isPlugged: Boolean? = false, works: Boolean = false) = apply { update(pcs.toList(), isPlugged, works, now) }

    private fun FirstStart.seeFor(ms: Long, vararg pcs: String, isPlugged: Boolean? = false) = apply {
        see(*pcs, isPlugged = isPlugged)
        now += ms
        see(*pcs, isPlugged = isPlugged)
    }

    private fun atHow() = FirstStart().seeFor(FirstStart.FOUND_MS, "a")

    @Test fun `only on a new install`() {
        assertTrue(FirstStart.isWanted(saved = null, isNewInstall = true, hasSettings = false))
        assertFalse("something is saved from before", FirstStart.isWanted(null, isNewInstall = true, hasSettings = true))
        assertFalse("an update", FirstStart.isWanted(null, isNewInstall = false, hasSettings = false))
        assertTrue("closed in the middle, and maybe updated since", FirstStart.isWanted(true, isNewInstall = false, hasSettings = true))
        assertFalse("over", FirstStart.isWanted(false, isNewInstall = true, hasSettings = true))
    }

    @Test fun `goes on by itself once a PC is there`() {
        val start = FirstStart().see()
        assertEquals(Step.FIND, start.step)
        start.see("a")
        assertEquals("long enough to see it first", Step.FIND, start.step)
        now += FirstStart.FOUND_MS
        start.see("a")
        assertEquals(Step.HOW, start.step)
        assertEquals("a", start.pc)
    }

    @Test fun `with several PCs, the user picks one`() {
        val start = FirstStart().seeFor(60_000, "a", "b")
        assertEquals(Step.FIND, start.step)
        start.pick("b")
        assertEquals(Step.HOW, start.step)
        assertEquals("b", start.pc)
    }

    @Test fun `a PC that goes away in between doesn't count`() {
        val start = FirstStart().see("a").seeFor(FirstStart.FOUND_MS)
        assertEquals(Step.FIND, start.step)
        start.see("a")
        assertEquals(Step.FIND, start.step)
    }

    @Test fun `goes on when the cable is plugged in, but not if it was before`() {
        assertEquals(Step.FIND, FirstStart().seeFor(60_000, isPlugged = true).step)
        assertEquals(Step.HOW, FirstStart().see().seeFor(FirstStart.FOUND_MS, isPlugged = true).step)
    }

    @Test fun `Android only says a moment after the start that the cable is plugged in`() =
        assertEquals(Step.FIND, FirstStart().see(isPlugged = null).seeFor(60_000, isPlugged = true).step)

    @Test fun `says what to do if no PC comes`() {
        val start = FirstStart().see()
        assertFalse(start.isLate(now))
        now += FirstStart.LATE_MS
        assertTrue(start.see().isLate(now))
        assertFalse(start.see("a").isLate(now))
    }

    @Test fun `over Wi-Fi`() {
        val start = atHow()
        start.useWifi(listOf("a"))
        assertEquals(Step.WIFI, start.step)
        assertEquals(Mode.AUTOMATIC, start.mode)
        assertTrue(start.see("a", works = true).isOver)
    }

    @Test fun `over Wi-Fi, but the PC is gone or was never there`() {
        val start = atHow()
        start.useWifi(emptyList())
        assertEquals(Step.FIND, start.step)
        assertEquals(3, start.number)
        start.seeFor(FirstStart.FOUND_MS, "b")
        assertEquals("it's clear by now how to connect", Step.WIFI, start.step)
        assertEquals("b", start.pc)
    }

    @Test fun `over the cable`() {
        val start = atHow()
        start.open(Step.CABLE)
        assertEquals(Mode.AUTOMATIC, start.mode)
        start.open(Step.OTHER)
        assertEquals(Mode.AUTOMATIC, start.mode)
        start.open(Step.MIDI)
        assertEquals(Mode.MIDI, start.mode)
        start.back()
        assertEquals(Step.OTHER, start.step)
        assertEquals(Mode.AUTOMATIC, start.mode)
    }

    @Test fun `over USB Tethering, which pairs like Wi-Fi`() {
        val start = atHow()
        start.open(Step.CABLE)
        start.open(Step.OTHER)
        start.useTethering()
        assertEquals(Step.FIND, start.step)
        assertEquals(Mode.TETHERING, start.mode)
        start.seeFor(FirstStart.FOUND_MS, "a")
        assertEquals(Step.WIFI, start.step)
        assertEquals(Mode.TETHERING, start.mode)
        assertEquals("kept once it works", Mode.TETHERING, start.see("a", works = true).mode)
    }

    @Test fun `over Bluetooth, with and without the PC app`() {
        val with = atHow()
        with.open(Step.BLUETOOTH)
        assertEquals(Mode.BLUETOOTH, with.mode)
        val without = FirstStart().see()
        without.open(Step.BLUETOOTH)
        assertEquals("only that works without it", Mode.PLAIN, without.mode)
        assertTrue(without.see(works = true).isOver)
        assertEquals(Mode.PLAIN, without.mode)
    }

    @Test fun `doesn't go on by itself after going back`() {
        val start = atHow()
        assertTrue(start.back())
        start.seeFor(60_000, "a")
        assertEquals(Step.FIND, start.step)
        start.pick("a")
        assertEquals(Step.HOW, start.step)
    }

    @Test fun `going back from the first step leaves the app`() {
        val start = FirstStart()
        assertFalse(start.back())
        assertEquals(Step.FIND, start.step)
    }

    @Test fun `skipping leaves everything automatic`() {
        val start = atHow()
        start.open(Step.BLUETOOTH)
        start.skip()
        assertTrue(start.isOver)
        assertNull(start.step)
        assertEquals(Mode.AUTOMATIC, start.mode)
    }

    @Test fun `the PC can connect by itself at any time`() {
        assertTrue(FirstStart().see(works = true).isOver)
        val start = atHow()
        start.open(Step.BLUETOOTH)
        assertTrue(start.see(works = true).isOver)
    }

    @Test fun `opened again, it doesn't end because of what works already`() {
        val again = FirstStart(before = Mode.WIFI)
        assertFalse(again.see(works = true).isOver)
        again.pick("a")
        assertFalse(again.see(works = true).isOver)
        again.open(Step.CABLE)
        assertTrue("that's the one to set up", again.see(works = true).isOver)
    }

    @Test fun `opened again, it leaves the user's mode alone until they choose a way`() {
        val again = FirstStart(before = Mode.BLUETOOTH)
        assertEquals(Mode.BLUETOOTH, again.mode)
        again.pick("a")
        assertEquals(Mode.BLUETOOTH, again.mode)
        again.useWifi(listOf("a"))
        assertEquals(Mode.AUTOMATIC, again.mode)
        again.back()
        assertEquals(Mode.BLUETOOTH, again.mode)
        again.open(Step.CABLE)
        again.skip()
        assertEquals(Mode.BLUETOOTH, again.mode)
    }

    @Test fun `opened again, a mode that already fits stays`() {
        val wifi = FirstStart(before = Mode.WIFI).apply { pick("a"); useWifi(listOf("a")) }
        assertEquals(Mode.WIFI, wifi.mode)
        val cable = FirstStart(before = Mode.WINUSB).apply { open(Step.CABLE) }
        assertEquals(Mode.WINUSB, cable.mode)
        val plain = FirstStart(before = Mode.PLAIN).apply { pick("a"); open(Step.BLUETOOTH) }
        assertEquals(Mode.PLAIN, plain.mode)
    }

    @Test fun `opened again, and Android starts the screen again`() {
        val again = FirstStart(FirstStart(before = Mode.PLAIN).apply { pick("a") }.toString())
        assertEquals(Mode.PLAIN, again.mode)
        assertTrue(again.isAgain)
        assertFalse(FirstStart(FirstStart().toString()).isAgain)
    }

    @Test fun `counts the steps`() {
        val start = FirstStart()
        assertEquals(1, start.number)
        start.pick("a")
        assertEquals(2, start.number)
        for (step in listOf(Step.CABLE, Step.OTHER, Step.MIDI)) {
            start.open(step)
            assertEquals(3, start.number)
        }
    }

    @Test fun `goes on where it was when Android starts the screen again`() {
        val start = atHow()
        start.open(Step.CABLE)
        val again = FirstStart(start.toString())
        assertEquals(Step.CABLE, again.step)
        assertEquals("a", again.pc)
        assertTrue(again.back())
        assertEquals(Step.HOW, again.step)
        for (broken in listOf("NOTHING|a", "HOW,|", "|", "x")) assertEquals(Step.FIND, FirstStart(broken).step)
    }
}
