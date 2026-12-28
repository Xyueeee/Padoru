package com.padoru.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns finger positions into a [GamepadState]. Each finger owns the control it landed on until it lifts, or slides
 * onto another one in the same group.
 */
class TouchMapper(private val layout: PadLayout) {
    private class Touch(var control: Control, val startX: Float, val startY: Float, var x: Float, var y: Float)

    private val touches = LinkedHashMap<Int, Touch>()

    val state: GamepadState
        get() = touches.values.fold(GamepadState()) { state, touch -> apply(touch, state) }

    fun down(pointer: Int, x: Float, y: Float) {
        val control = layout.hit(x, y) ?: return
        touches[pointer] = Touch(control, x, y, x, y)
    }

    fun move(pointer: Int, x: Float, y: Float) {
        val touch = touches[pointer] ?: return
        touch.x = x
        touch.y = y
        val group = SLIDE_GROUPS.find { touch.control.action in it } ?: return
        layout.hit(x, y)?.takeIf { it.action in group }?.let { touch.control = it }
    }

    fun up(pointer: Int) {
        touches.remove(pointer)
    }

    fun cancel() = touches.clear()

    private fun apply(touch: Touch, state: GamepadState): GamepadState =
        when (val action = touch.control.action) {
            is Action.Press -> state.copy(buttons = state.buttons + action.button)
            is Action.Trigger -> if (action.left) state.copy(leftTrigger = 1f) else state.copy(rightTrigger = 1f)
            is Action.Stick -> {
                // Measured from where the thumb landed, so touching off-centre doesn't jerk the stick.
                val dx = (touch.x - touch.startX) / touch.control.halfWidth
                val dy = (touch.y - touch.startY) / touch.control.halfWidth
                val scale = 1f / max(1f, hypot(dx, dy))
                if (action.left) state.copy(leftX = dx * scale, leftY = dy * scale)
                else state.copy(rightX = dx * scale, rightY = dy * scale)
            }
            Action.DirectionPad -> state.copy(dpad = direction(touch))
        }

    private fun direction(touch: Touch): Dpad {
        val control = touch.control
        if (control.distance(touch.x, touch.y) < DPAD_DEAD_ZONE) return Dpad.NEUTRAL
        // Clockwise from up, in eighths of a turn.
        val turn = atan2(touch.x - control.cx, control.cy - touch.y) / (PI.toFloat() / 4)
        return Dpad.entries[Math.floorMod(turn.roundToInt(), 8)]
    }

    private companion object {
        const val DPAD_DEAD_ZONE = 0.2f

        /** Leaves out buttons like Start, which are easily hit by accident. */
        val SLIDE_GROUPS = listOf(
            listOf(Button.A, Button.B, Button.X, Button.Y).map { Action.Press(it) },
            listOf(Action.Trigger(left = true), Action.Press(Button.LB)),
            listOf(Action.Press(Button.RB), Action.Trigger(left = false)),
        )
    }
}
