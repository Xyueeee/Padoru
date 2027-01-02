package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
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

    private fun steered(action: Action, steering: Steering?): Pair<TouchMapper, Control> {
        val control = Control(action, 500f, 500f, 100f, 100f, round = true, steering)
        return TouchMapper(PadLayout(listOf(control))) to control
    }

    @Test fun `a D-pad used as a joystick goes by where the thumb landed, and the game still gets a D-pad`() {
        val (mapper, _) = steered(Action.DirectionPad, Steering.STICK)
        mapper.down(0, 560f, 470f)
        assertEquals("only touched", GamepadState(), mapper.state)
        mapper.move(0, 570f, 470f)
        assertEquals("a shaking thumb", GamepadState(), mapper.state)
        val ways = listOf(0 to -1, 1 to -1, 1 to 0, 1 to 1, 0 to 1, -1 to 1, -1 to 0, -1 to -1)
        for ((way, dpad) in ways.zip(Dpad.entries.filter { it != Dpad.NEUTRAL })) {
            mapper.move(0, 560f + way.first * 60, 470f + way.second * 60)
            assertEquals("$way", GamepadState(dpad = dpad), mapper.state)
        }
        mapper.up(0)
        assertEquals(GamepadState(), mapper.state)
    }

    @Test fun `a stick used as a D-pad is tilted all the way in 8 directions`() {
        val (left, _) = steered(Action.Stick(left = true), Steering.CROSS)
        left.down(0, 500f, 500f)
        assertEquals("the middle", GamepadState(), left.state)
        left.move(0, 560f, 503f)
        assertEquals(GamepadState(leftX = 1f), left.state)
        left.move(0, 498f, 420f)
        assertEquals(GamepadState(leftY = -1f), left.state)
        left.move(0, 440f, 560f)
        assertEquals(-0.7071f, left.state.leftX, 0.001f)
        assertEquals(0.7071f, left.state.leftY, 0.001f)
        assertEquals("only the stick", Dpad.NEUTRAL, left.state.dpad)
        val (right, _) = steered(Action.Stick(left = false), Steering.CROSS)
        right.down(0, 420f, 500f)
        assertEquals(GamepadState(rightX = -1f), right.state)
    }

    @Test fun `choosing what it already is changes nothing`() {
        for ((action, own) in listOf(Action.DirectionPad to Steering.CROSS, Action.Stick(left = true) to Steering.STICK)) for ((x, y) in listOf(540f to 500f, 420f to 610f, 505f to 502f)) {
            val states = listOf(null, own).map { s -> steered(action, s).first.apply { down(0, 510f, 480f); move(0, x, y) }.state }
            assertEquals(states[0], states[1])
        }
    }

    @Test fun `a thumb resting on a second D-pad or stick doesn't stop the first`() {
        for (action in listOf(Action.DirectionPad, Action.Stick(left = true))) {
            val mapper = TouchMapper(PadLayout(listOf(Control(action, 100f, 100f, 50f, 50f, true), Control(action, 400f, 100f, 50f, 50f, true))))
            mapper.down(0, 100f, 100f)
            mapper.move(0, 145f, 100f)
            val held = mapper.state
            assertNotEquals(GamepadState(), held)
            mapper.down(1, 400f, 100f)
            assertEquals(held, mapper.state)
        }
    }

    /** A linear one in the middle of nothing, whose corner is at 100, 100. */
    private fun linear(full: Edge?, halfWidth: Float, halfHeight: Float, round: Boolean = false) =
        TouchMapper(PadLayout(listOf(Control(Action.Trigger(left = false), 100f + halfWidth, 100f + halfHeight, halfWidth, halfHeight, round, full = full))))

    @Test fun `a linear trigger goes to 1 at any edge, whatever its shape`() {
        for ((halfWidth, halfHeight, round) in listOf(Triple(100f, 20f, false), Triple(20f, 100f, false), Triple(50f, 50f, true))) for (full in Edge.entries) {
            val pad = linear(full, halfWidth, halfHeight, round)
            /** @param part How far it is from the edge that's 0. */
            fun at(part: Float) = when (full) {
                Edge.TOP -> 100f + halfWidth to 100f + 2 * halfHeight * (1 - part)
                Edge.BOTTOM -> 100f + halfWidth to 100f + 2 * halfHeight * part
                Edge.LEFT -> 100f + 2 * halfWidth * (1 - part) to 100f + halfHeight
                Edge.RIGHT -> 100f + 2 * halfWidth * part to 100f + halfHeight
            }
            fun value(part: Float) = at(part).let { (x, y) -> pad.move(0, x, y); pad.state.rightTrigger }
            at(0.5f).let { (x, y) -> pad.down(0, x, y) }
            val name = "$full, $halfWidth x $halfHeight"
            assertEquals(name, 0.5f, pad.state.rightTrigger, 0.001f)
            assertEquals("$name: the other way doesn't matter", 0.5f, at(0.5f).let { (x, y) -> if (full == Edge.TOP || full == Edge.BOTTOM) pad.move(0, x + 9f, y) else pad.move(0, x, y + 9f); pad.state.rightTrigger }, 0.001f)
            for (part in listOf(-3f, 0f, 0.05f, 0.1f)) assertEquals("$name at $part", 0.01f, value(part), 0.001f)
            assertEquals(name, 0.25f, value(0.3f), 0.001f)
            assertEquals(name, 0.75f, value(0.7f), 0.001f)
            for (part in listOf(0.9f, 0.95f, 1f, 4f)) assertEquals("$name at $part", 1f, value(part), 0f)
            pad.up(0)
            assertEquals(name, GamepadState(), pad.state)
        }
    }

    @Test fun `a tactile trigger is 1 everywhere`() {
        val pad = linear(null, 100f, 20f)
        pad.down(0, 101f, 101f)
        assertEquals(1f, pad.state.rightTrigger)
        pad.move(0, 900f, 900f)
        assertEquals(1f, pad.state.rightTrigger)
    }

    @Test fun `sliding from a linear trigger onto its shoulder button lets go of it, and back`() {
        for (full in Edge.entries) {
            val items = Presets.STANDARD.items.map { if (it.action is Action.Trigger) it.copy(full = full) else it }
            val layout = Presets.STANDARD.copy(items = items).layout(0f, 0f, 2400f, 1080f)
            fun at(action: Action) = layout.controls.first { it.action == action }
            val (trigger, shoulder) = at(Action.Trigger(left = true)) to at(Action.Press(Button.LB))
            val pad = TouchMapper(layout)
            pad.down(0, trigger.cx, trigger.cy)
            assertEquals(0.5f, pad.state.leftTrigger, 0.001f)
            pad.move(0, shoulder.cx, shoulder.cy)
            assertEquals(GamepadState(buttons = setOf(Button.LB)), pad.state)
            pad.move(0, trigger.cx, trigger.cy)
            assertEquals(emptySet<Button>(), pad.state.buttons)
            assertEquals(0.5f, pad.state.leftTrigger, 0.001f)
        }
    }

    @Test fun `of two for the same trigger, the one that's further counts`() {
        fun one(x: Float) = Control(Action.Trigger(left = true), x, 100f, 50f, 50f, false, full = Edge.TOP)
        val pad = TouchMapper(PadLayout(listOf(one(100f), one(300f))))
        pad.down(0, 100f, 60f)
        pad.down(1, 300f, 130f)
        assertEquals(1f, pad.state.leftTrigger)
        pad.up(0)
        assertEquals(0.125f, pad.state.leftTrigger, 0.001f)
    }

    private fun felt(item: Control.() -> Control = { this }) = TouchMapper(PadLayout(layout.controls.map { it.copy(press = Strength.LIGHT, end = Strength.STRONG).item() }))

    @Test fun `each button is felt as the user wants it, once for each press`() {
        val pad = felt { if (action == Action.Press(Button.B)) copy(press = Strength.OFF) else this }
        pad.down(0, 100f, 100f)
        assertEquals(Strength.LIGHT, pad.takeFelt())
        assertEquals("only once", Strength.OFF, pad.takeFelt())
        pad.move(0, 102f, 100f)
        assertEquals("still the same press", Strength.OFF, pad.takeFelt())
        pad.move(0, 150f, 100f)
        assertEquals("the next one is off", Strength.OFF, pad.takeFelt())
        pad.move(0, 100f, 100f)
        assertEquals("and back", Strength.LIGHT, pad.takeFelt())
        pad.up(0)
        assertEquals("not when it's let go", Strength.OFF, pad.takeFelt())
        pad.down(0, 300f, 100f)
        assertEquals("a tactile trigger has no end", Strength.LIGHT, pad.takeFelt())
    }

    @Test fun `of two presses at once, the harder one is felt`() {
        val pad = felt { if (action == Action.Press(Button.A)) copy(press = Strength.STRONG) else this }
        pad.down(0, 100f, 100f)
        pad.down(1, 200f, 100f)
        assertEquals(Strength.STRONG, pad.takeFelt())
    }

    @Test fun `a linear trigger is felt when it's touched and when it's full, each on its own`() {
        fun trigger(press: Strength, end: Strength) = felt { if (action is Action.Trigger) copy(full = Edge.TOP, press = press, end = end) else this }
        val pad = trigger(Strength.LIGHT, Strength.STRONG)
        pad.down(0, 300f, 118f)
        assertEquals(Strength.LIGHT, pad.takeFelt())
        for (y in listOf(110f, 100f, 90f)) {
            pad.move(0, 300f, y)
            assertEquals("not at $y", Strength.OFF, pad.takeFelt())
        }
        pad.move(0, 300f, 80f)
        assertEquals(Strength.STRONG, pad.takeFelt())
        for (y in listOf(84.5f, 80f, 84.5f, 80f)) {
            pad.move(0, 300f, y)
            assertEquals("a thumb that trembles there isn't felt again", Strength.OFF, pad.takeFelt())
        }
        pad.move(0, 300f, 100f)
        pad.move(0, 300f, 80f)
        assertEquals("but pulling it again is", Strength.STRONG, pad.takeFelt())
        val onlyEnd = trigger(Strength.OFF, Strength.LIGHT)
        onlyEnd.down(0, 300f, 118f)
        assertEquals(Strength.OFF, onlyEnd.takeFelt())
        onlyEnd.move(0, 300f, 80f)
        assertEquals(Strength.LIGHT, onlyEnd.takeFelt())
        val onlyStart = trigger(Strength.LIGHT, Strength.OFF)
        onlyStart.down(0, 300f, 80f)
        assertEquals("touched right at the end", Strength.LIGHT, onlyStart.takeFelt())
    }

    @Test fun `each new direction of a D-pad is felt, and a joystick isn't`() {
        val pad = felt()
        pad.down(0, 500f, 820f)
        assertEquals(Strength.LIGHT, pad.takeFelt())
        pad.move(0, 580f, 900f)
        assertEquals(Strength.LIGHT, pad.takeFelt())
        pad.move(0, 500f, 900f)
        assertEquals("nothing is pressed in the middle", Strength.OFF, pad.takeFelt())
        pad.down(1, 500f, 500f)
        pad.move(1, 560f, 500f)
        assertEquals(Strength.OFF, pad.takeFelt())
        val cross = felt { if (action == Action.Stick(true)) copy(steering = Steering.CROSS) else this }
        cross.down(0, 500f, 420f)
        assertEquals("unless it's pressed like a D-pad", Strength.LIGHT, cross.takeFelt())
    }

    @Test fun `turning a linear trigger changes its direction, and turning it back changes nothing`() {
        for (edge in Edge.entries) {
            assertEquals(!edge.isVertical, edge.turned.isVertical)
            assertEquals(edge, edge.turned.turned)
        }
    }

    private fun mapper(vararg controls: Control) = TouchMapper(PadLayout(controls.toList()))
    private fun at(action: Action, x: Float, turbo: Int? = null) = Control(action, x, 100f, 20f, 20f, true, press = Strength.LIGHT, turbo = turbo)

    @Test fun `direction buttons add up, and opposite ones cancel each other`() {
        val pad = mapper(at(Action.Arrow(Dpad.LEFT), 100f), at(Action.Arrow(Dpad.RIGHT), 200f), at(Action.Arrow(Dpad.UP), 300f))
        pad.down(0, 100f, 100f)
        assertEquals(Dpad.LEFT, pad.state.dpad)
        pad.down(1, 300f, 100f)
        assertEquals(Dpad.UP_LEFT, pad.state.dpad)
        pad.down(2, 200f, 100f)
        assertEquals(Dpad.UP, pad.state.dpad)
        pad.up(0)
        assertEquals(Dpad.UP_RIGHT, pad.state.dpad)
    }

    @Test fun `an arrow and the D-pad add up, whichever was first`() {
        for (isArrowFirst in listOf(true, false)) {
            val pad = mapper(at(Action.Arrow(Dpad.UP), 100f), at(Action.DirectionPad, 300f))
            val (arrow, cross) = if (isArrowFirst) 0 to 1 else 1 to 0
            for (pointer in 0..1) if (pointer == arrow) pad.down(pointer, 100f, 100f) else pad.down(pointer, 300f + 9f, 100f)
            assertEquals(Dpad.UP_RIGHT, pad.state.dpad)
            pad.up(arrow)
            assertEquals(Dpad.RIGHT, pad.state.dpad)
            pad.down(arrow, 100f, 100f)
            pad.up(cross)
            assertEquals(Dpad.UP, pad.state.dpad)
        }
    }

    @Test fun `a thumb slides between direction buttons and feels each`() {
        val pad = mapper(at(Action.Arrow(Dpad.LEFT), 100f), at(Action.Arrow(Dpad.DOWN), 150f))
        pad.down(0, 100f, 100f)
        assertEquals(Strength.LIGHT, pad.takeFelt())
        pad.move(0, 150f, 100f)
        assertEquals(Dpad.DOWN, pad.state.dpad)
        assertEquals(Strength.LIGHT, pad.takeFelt())
    }

    @Test fun `turbo only counts while nothing else holds the same button`() {
        val a = Action.Press(Button.A)
        val pad = mapper(at(a, 100f, turbo = 10), at(a, 300f))
        pad.down(0, 100f, 100f)
        assertEquals(Touched(GamepadState(buttons = setOf(Button.A)), turbo = mapOf(a to 10)), pad.touched)
        pad.down(1, 300f, 100f)
        assertEquals(emptyMap<Action, Int>(), pad.touched.turbo)
    }

    @Test fun `extra keys are told apart, are nothing for the game, and are felt once`() {
        val pad = mapper(at(Action.Extra(2), 100f))
        pad.down(0, 100f, 100f)
        assertEquals(Touched(extras = setOf(2)), pad.touched)
        assertEquals(Strength.LIGHT, pad.takeFelt())
        pad.move(0, 101f, 100f)
        assertEquals(Strength.OFF, pad.takeFelt())
    }

    @Test fun `the turbo button is only told, and felt`() {
        val pad = mapper(at(Action.Turbo, 100f))
        pad.down(0, 100f, 100f)
        assertEquals(Touched(isTurbo = true), pad.touched)
        assertEquals(Strength.LIGHT, pad.takeFelt())
    }

    @Test fun `it tells which buttons vibrate with their turbo`() {
        val a = Action.Press(Button.A)
        fun feels(turbo: Int?, feelsTurbo: Boolean) = mapper(at(a, 100f).copy(press = Strength.STRONG, turbo = turbo, feelsTurbo = feelsTurbo)).run {
            down(0, 100f, 100f)
            touched.feels
        }
        assertEquals(mapOf(a to Strength.STRONG), feels(10, true))
        assertEquals(emptyMap<Action, Strength>(), feels(10, false))
        assertEquals("no turbo", emptyMap<Action, Strength>(), feels(null, true))
    }

    @Test fun `turbo is told for each direction, and only while nothing else holds it`() {
        val pad = mapper(at(Action.DirectionPad, 100f, turbo = 10), at(Action.Arrow(Dpad.UP), 300f), at(Action.Stick(left = true), 500f, turbo = 5))
        pad.down(0, 114f, 86f)
        assertEquals(mapOf(Action.Arrow(Dpad.UP) to 10, Action.Arrow(Dpad.RIGHT) to 10), pad.touched.turbo)
        pad.down(1, 300f, 100f)
        assertEquals(mapOf(Action.Arrow(Dpad.RIGHT) to 10), pad.touched.turbo)
        pad.up(0); pad.up(1)
        pad.down(2, 500f, 100f)
        assertEquals("not pushed yet", emptyMap<Action, Int>(), pad.touched.turbo)
        pad.move(2, 510f, 100f)
        assertEquals(mapOf(Action.Stick(left = true) to 5), pad.touched.turbo)
    }

    @Test fun `it tells what always has turbo, and only while nothing else holds the same button`() {
        val a = Action.Press(Button.A)
        val pad = mapper(at(a, 100f, turbo = 5).copy(alwaysTurbo = true), at(a, 300f, turbo = 10))
        pad.down(0, 100f, 100f)
        assertEquals(setOf<Action>(a), pad.touched.always)
        pad.down(1, 300f, 100f)
        assertEquals(emptySet<Action>(), pad.touched.always)
    }
}
