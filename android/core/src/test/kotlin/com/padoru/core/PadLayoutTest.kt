package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PadLayoutTest {
    private val screens = listOf(1920f to 1080f, 2400f to 1080f, 1600f to 1200f, 1280f to 720f)

    @Test fun `every input has exactly one control`() {
        val expected = Button.entries.map { Action.Press(it) } + Action.DirectionPad +
            listOf(true, false).flatMap { listOf(Action.Stick(it), Action.Trigger(it)) }
        val actual = Presets.STANDARD.layout(0f, 0f, 1920f, 1080f).controls.map { it.action }
        assertEquals(expected.size, actual.size)
        assertEquals(expected.toSet(), actual.toSet())
    }

    @Test fun `controls stay on screen without overlapping`() {
        for ((w, h) in screens) {
            val controls = Presets.STANDARD.layout(0f, 0f, w, h).controls
            assertTrue(controls.isNotEmpty())
            for (c in controls) {
                assertTrue("$c off $w x $h", c.cx - c.halfWidth >= 0 && c.cx + c.halfWidth <= w)
                assertTrue("$c off $w x $h", c.cy - c.halfHeight >= 0 && c.cy + c.halfHeight <= h)
            }
            for (a in controls) for (b in controls) if (a !== b) {
                val dx = Math.abs(a.cx - b.cx); val dy = Math.abs(a.cy - b.cy)
                val apart = if (a.round && b.round) Math.hypot(dx.toDouble(), dy.toDouble()) >= a.halfWidth + b.halfWidth
                else dx >= a.halfWidth + b.halfWidth || dy >= a.halfHeight + b.halfHeight
                assertTrue("${a.action} overlaps ${b.action} on $w x $h", apart)
            }
        }
    }

    @Test fun `touching the middle of a control hits it`() {
        val layout = Presets.STANDARD.layout(0f, 0f, 2400f, 1080f)
        assertTrue(layout.controls.isNotEmpty())
        for (c in layout.controls) assertEquals(c, layout.hit(c.cx, c.cy))
    }

    @Test fun `a near miss still counts`() {
        val layout = Presets.STANDARD.layout(0f, 0f, 2400f, 1080f)
        val a = layout.controls.first { it.action == Action.Press(Button.A) }
        assertEquals(a, layout.hit(a.cx, a.cy + a.halfHeight * 1.15f))
    }

    @Test fun `empty space hits nothing`() {
        val layout = Presets.STANDARD.layout(0f, 0f, 2400f, 1080f)
        assertTrue(layout.controls.isNotEmpty())
        assertNull(layout.hit(1200f, 1000f))
    }

    @Test fun `layout moves clear of a camera cutout`() {
        val plain = Presets.STANDARD.layout(0f, 0f, 2000f, 1000f).controls
        val inset = Presets.STANDARD.layout(100f, 0f, 2000f, 1000f).controls
        assertTrue(plain.isNotEmpty())
        assertEquals(plain.map { it.cx + 100f }, inset.map { it.cx })
    }
}
