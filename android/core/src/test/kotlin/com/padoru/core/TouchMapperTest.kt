package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TouchMapperTest {
    private val layout = PadLayout(
        listOf(
            Control(Action.Press(Button.A), 100f, 100f, 20f, 20f, true),
            Control(Action.Press(Button.B), 150f, 100f, 20f, 20f, true),
            Control(Action.Press(Button.START), 200f, 100f, 20f, 20f, true),
            Control(Action.Trigger(true), 300f, 100f, 40f, 20f, false),
            Control(Action.Stick(true), 500f, 500f, 100f, 100f, true),
            Control(Action.Stick(false), 800f, 500f, 100f, 100f, true),
            Control(Action.DirectionPad, 500f, 900f, 100f, 100f, true),
        ),
    )
    private val pad = TouchMapper(layout)

    @Test fun `several fingers press at once and release separately`() {
        pad.down(0, 100f, 100f)
        pad.down(1, 300f, 100f)
        assertEquals(GamepadState(buttons = setOf(Button.A), leftTrigger = 1f), pad.state)
        pad.up(0)
        assertEquals(GamepadState(leftTrigger = 1f), pad.state)
    }

    @Test fun `button stays held while another finger also holds it`() {
        pad.down(0, 100f, 100f)
        pad.down(1, 101f, 100f)
        pad.up(0)
        assertEquals(setOf(Button.A), pad.state.buttons)
    }

    @Test fun `thumb slides between face buttons`() {
        pad.down(0, 100f, 100f)
        pad.move(0, 150f, 100f)
        assertEquals(setOf(Button.B), pad.state.buttons)
    }

    @Test fun `finger slides between bumper and trigger both ways`() {
        val controls = Presets.STANDARD.layout(0f, 0f, 2400f, 1080f)
        fun at(action: Action) = controls.controls.first { it.action == action }
        val sides = listOf(Button.LB to Action.Trigger(left = true), Button.RB to Action.Trigger(left = false))
        for ((button, trigger) in sides) {
            val bumper = at(Action.Press(button))
            for ((from, to) in listOf(bumper to at(trigger), at(trigger) to bumper)) {
                val mapper = TouchMapper(controls)
                mapper.down(0, from.cx, from.cy)
                val start = mapper.state
                for (step in 1..100) {
                    mapper.move(0, from.cx + (to.cx - from.cx) * step / 100, from.cy)
                    assertNotEquals("$button lets go halfway", GamepadState(), mapper.state)
                }
                val direct = TouchMapper(controls).apply { down(0, to.cx, to.cy) }.state
                assertNotEquals(start, mapper.state)
                assertEquals(direct, mapper.state)
            }
        }
    }

    @Test fun `finger cannot slide from a bumper onto a face button`() {
        val controls = Presets.STANDARD.layout(0f, 0f, 2400f, 1080f)
        val rb = controls.controls.first { it.action == Action.Press(Button.RB) }
        val y = controls.controls.first { it.action == Action.Press(Button.Y) }
        val mapper = TouchMapper(controls)
        mapper.down(0, rb.cx, rb.cy)
        mapper.move(0, y.cx, y.cy)
        assertEquals(setOf(Button.RB), mapper.state.buttons)
    }

    @Test fun `thumb cannot slide onto start by accident`() {
        pad.down(0, 150f, 100f)
        pad.move(0, 200f, 100f)
        assertEquals(setOf(Button.B), pad.state.buttons)
    }

    @Test fun `stick measures from where the thumb landed`() {
        pad.down(0, 520f, 510f)
        assertEquals(GamepadState(), pad.state)
        pad.move(0, 570f, 485f)
        assertEquals(0.5f, pad.state.leftX, 1e-4f)
        assertEquals(-0.25f, pad.state.leftY, 1e-4f)
    }

    @Test fun `stick is limited to a circle and keeps the finger outside it`() {
        pad.down(0, 800f, 500f)
        pad.move(0, 1100f, 900f)
        assertEquals(0.6f, pad.state.rightX, 1e-4f)
        assertEquals(0.8f, pad.state.rightY, 1e-4f)
    }

    @Test fun `stick recentres on release`() {
        pad.down(0, 500f, 500f)
        pad.move(0, 600f, 500f)
        pad.up(0)
        assertEquals(GamepadState(), pad.state)
    }

    @Test fun `dpad gives eight directions with a neutral middle`() {
        pad.down(0, 500f, 900f)
        assertEquals(Dpad.NEUTRAL, pad.state.dpad)
        val offsets = listOf(0 to -60, 50 to -50, 60 to 0, 50 to 50, 0 to 60, -50 to 50, -60 to 0, -50 to -50)
        for ((i, o) in offsets.withIndex()) {
            pad.move(0, 500f + o.first, 900f + o.second)
            assertEquals(Dpad.entries[i], pad.state.dpad)
        }
    }

    @Test fun `cancel releases everything`() {
        pad.down(0, 100f, 100f)
        pad.down(1, 500f, 850f)
        pad.cancel()
        assertEquals(GamepadState(), pad.state)
    }

    @Test fun `a finger that started on empty space does nothing`() {
        pad.down(0, 10f, 10f)
        pad.move(0, 100f, 100f)
        assertEquals(GamepadState(), pad.state)
    }
}
