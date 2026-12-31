package com.padoru.core

import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTest {
    private fun with(place: Place, hidden: Boolean = false) = Profile("x", "X", Preset.STANDARD, listOf(Item(Action.Press(Button.A), place, hidden)))

    /** How v1.3 placed them, which must never change. */
    private fun v13(left: Float, top: Float, width: Float, height: Float): List<Control> {
        val unit = min(height / 100f, width / 178f)
        val w = width / unit
        val yOffset = height / unit - 100f
        fun control(action: Action, x: Float, y: Float, hw: Float, hh: Float = hw, round: Boolean = true) =
            Control(action, left + x * unit, top + (y + yOffset) * unit, hw * unit, hh * unit, round)
        return listOf(
            control(Action.Trigger(left = true), 17f, 12f, 13f, 7.5f, round = false),
            control(Action.Press(Button.LB), 46f, 12f, 13f, 7.5f, round = false),
            control(Action.Press(Button.RB), w - 46f, 12f, 13f, 7.5f, round = false),
            control(Action.Trigger(left = false), w - 17f, 12f, 13f, 7.5f, round = false),
            control(Action.Stick(left = true), 28f, 46f, 18f),
            control(Action.DirectionPad, 54f, 80f, 16f),
            control(Action.Stick(left = false), w - 54f, 80f, 16f),
            control(Action.Press(Button.Y), w - 28f, 34f, 7.5f),
            control(Action.Press(Button.B), w - 16f, 46f, 7.5f),
            control(Action.Press(Button.A), w - 28f, 58f, 7.5f),
            control(Action.Press(Button.X), w - 40f, 46f, 7.5f),
            control(Action.Press(Button.LS), 14f, 85f, 7f),
            control(Action.Press(Button.RS), w - 14f, 85f, 7f),
            control(Action.Press(Button.BACK), w / 2 - 15f, 44f, 5f),
            control(Action.Press(Button.GUIDE), w / 2, 44f, 6f),
            control(Action.Press(Button.START), w / 2 + 15f, 44f, 5f),
        )
    }

    @Test fun `standard is exactly what it was`() {
        for ((w, h) in listOf(2400f to 1080f, 1600f to 720f, 2560f to 1600f, 1280f to 720f)) for (left in listOf(0f, 118f)) {
            val old = v13(left, 0f, w - left, h)
            val new = Presets.STANDARD.layout(left, 0f, w - left, h).controls
            assertEquals(old.map { it.action to it.round }, new.map { it.action to it.round })
            for ((a, b) in old.zip(new)) {
                val name = "${a.action} on $w x $h"
                assertEquals(name, a.cx, b.cx, 0.01f)
                assertEquals(name, a.cy, b.cy, 0.01f)
                assertEquals(name, a.halfWidth, b.halfWidth, 0.01f)
                assertEquals(name, a.halfHeight, b.halfHeight, 0.01f)
            }
        }
    }

    @Test fun `each anchor keeps its distance on a wider screen`() {
        fun x(anchor: Anchor, width: Float) = with(Place(anchor, 20f, 50f, 5f)).layout(0f, 0f, width, 1000f).controls.single().cx
        assertEquals(listOf(200f, 1200f, 1800f), Anchor.entries.map { x(it, 2000f) })
        assertEquals(listOf(200f, 1700f, 2800f), Anchor.entries.map { x(it, 3000f) })
    }

    @Test fun `hidden ones can't be seen or touched`() {
        assertEquals(1, with(Place(Anchor.LEFT, 20f, 50f, 5f)).layout(0f, 0f, 2000f, 1000f).controls.size)
        assertEquals(0, with(Place(Anchor.LEFT, 20f, 50f, 5f), hidden = true).layout(0f, 0f, 2000f, 1000f).controls.size)
    }

    @Test fun `everything stays on a screen that's narrower or squarer than the one it was made for`() {
        val places = Anchor.entries.flatMap { a -> listOf(-60f, 0f, 90f, 230f).flatMap { x -> listOf(-70f, 0f, 50f, 100f, 300f).map { y -> Place(a, x, y, 13f, 7.5f, false) } } }
        for ((w, h) in listOf(1280f to 720f, 1024f to 768f, 2400f to 1080f, 700f to 700f)) for (place in places) {
            val c = with(place).layout(50f, 10f, w, h).controls.single()
            val name = "$place on $w x $h"
            assertTrue(name, c.cx - c.halfWidth >= 50f - 0.01f && c.cx + c.halfWidth <= 50f + w + 0.01f)
            assertTrue(name, c.cy - c.halfHeight >= 10f - 0.01f && c.cy + c.halfHeight <= 10f + h + 0.01f)
        }
    }

    @Test fun `one that's larger than the screen is in the middle`() {
        val c = with(Place(Anchor.LEFT, 20f, 50f, 150f)).layout(0f, 0f, 1780f, 1000f).controls.single()
        assertEquals(890f to 500f, c.cx to c.cy)
    }
}
