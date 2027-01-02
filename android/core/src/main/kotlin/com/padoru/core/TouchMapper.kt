package com.padoru.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns finger positions into what they press. Each finger owns the control it landed on until it lifts, or slides
 * onto another one in the same group.
 */
class TouchMapper(private val layout: PadLayout) {
    private class Touch(var control: Control, val startX: Float, val startY: Float, var x: Float, var y: Float) {
        /** What it alone presses. */
        var gave = GamepadState()

        /** What of it can have turbo. */
        val parts get() = gave.parts

        /** Whether the end of a trigger was felt, and not left since. */
        var wasFull = false

        /** The same for what's only pressed, until the finger slides onto another one. */
        var wasFelt = false
    }

    private val touches = LinkedHashMap<Int, Touch>()
    private var felt = Strength.OFF

    val touched: Touched
        get() {
            val controls = touches.values.map { it.control }
            val holding = touches.values.flatMap { touch -> touch.parts.map { it to touch.control } }.groupBy({ it.first }) { it.second }
            return Touched(
                state,
                holding.filterValues { all -> all.all { it.turbo != null } }.mapValues { (_, all) -> all.first().turbo!! },
                controls.mapNotNull { (it.action as? Action.Extra)?.number }.toSet(),
                isTurbo = controls.any { it.action == Action.Turbo },
                always = holding.filterValues { all -> all.all { it.turbo != null && it.alwaysTurbo } }.keys,
                feels = holding.mapValues { (_, all) -> all.filter { it.turbo != null && it.feelsTurbo }.maxOfOrNull { it.press } ?: Strength.OFF }.filterValues { it != Strength.OFF },
            )
        }

    /** All of it as if nothing had turbo. */
    val state: GamepadState
        get() = touches.values.fold(GamepadState()) { state, touch -> apply(touch, state) }

    fun down(pointer: Int, x: Float, y: Float) {
        val control = layout.hit(x, y) ?: return
        touches[pointer] = Touch(control, x, y, x, y).also(::feel)
    }

    fun move(pointer: Int, x: Float, y: Float) {
        val touch = touches[pointer] ?: return
        touch.x = x
        touch.y = y
        SLIDE_GROUPS.find { touch.control.action in it }?.let { group -> layout.hit(x, y)?.takeIf { it.action in group }?.let {
            if (it.action != touch.control.action) touch.wasFelt = false
            touch.control = it
        } }
        feel(touch)
    }

    /** How what was pressed since the last call feels. The hardest one counts. */
    fun takeFelt() = felt.also { felt = Strength.OFF }

    private fun feel(touch: Touch) {
        val before = touch.gave
        val now = apply(touch, GamepadState())
        touch.gave = now
        val control = touch.control
        val isPress = when (val action = control.action) {
            is Action.Press -> action.button !in before.buttons
            is Action.Trigger -> {
                val value = max(now.leftTrigger, now.rightTrigger)
                if (control.full != null && value == 1f && !touch.wasFull) felt = maxOf(felt, control.end)
                if (value == 1f || value < END_LEFT) touch.wasFull = value == 1f
                max(before.leftTrigger, before.rightTrigger) == 0f
            }
            is Action.Stick -> control.usedAs == Steering.CROSS && now != before && now != GamepadState()
            Action.DirectionPad -> now.dpad != before.dpad && now.dpad != Dpad.NEUTRAL
            is Action.Arrow, is Action.Extra, Action.Turbo -> !touch.wasFelt
        }
        touch.wasFelt = true
        if (isPress) felt = maxOf(felt, control.press)
    }

    fun up(pointer: Int) {
        touches.remove(pointer)
    }

    fun cancel() = touches.clear()

    private fun apply(touch: Touch, state: GamepadState): GamepadState =
        when (val action = touch.control.action) {
            is Action.Press, is Action.Arrow, is Action.Extra, Action.Turbo -> state.with(action)
            is Action.Trigger -> state.with(action, pull(touch))
            is Action.Stick -> {
                val (x, y) = if (touch.control.usedAs == Steering.CROSS) direction(touch).let { it.x to it.y } else tilt(touch)
                // A thumb that only rests on a second one doesn't stop the first.
                if (x == 0f && y == 0f) state else if (action.left) state.copy(leftX = x, leftY = y) else state.copy(rightX = x, rightY = y)
            }
            Action.DirectionPad -> state.copy(dpad = Dpad.of(state.dpad.arrows + direction(touch).arrows))
        }

    /** Measured from where the thumb landed, so touching off-centre doesn't jerk the stick. */
    private fun tilt(touch: Touch): Pair<Float, Float> {
        val dx = (touch.x - touch.startX) / touch.control.halfWidth
        val dy = (touch.y - touch.startY) / touch.control.halfWidth
        val scale = 1f / max(1f, hypot(dx, dy))
        return dx * scale to dy * scale
    }

    /** Where the finger is between the two edges is the value. Past them, it stays what it was there. */
    private fun pull(touch: Touch): Float {
        val control = touch.control
        val x = (touch.x - control.cx) / control.halfWidth
        val y = (touch.y - control.cy) / control.halfHeight
        val toFull = when (control.full ?: return 1f) {
            Edge.TOP -> -y
            Edge.BOTTOM -> y
            Edge.LEFT -> -x
            Edge.RIGHT -> x
        }
        return ((toFull / (1 - PULL_ENDS) + 1) / 2).coerceIn(LEAST_PULL, 1f)
    }

    private fun direction(touch: Touch): Dpad {
        val control = touch.control
        val isStick = control.usedAs == Steering.STICK
        val (x, y) = if (isStick) tilt(touch) else (touch.x - control.cx) / control.halfWidth to (touch.y - control.cy) / control.halfHeight
        if (hypot(x, y) < if (isStick) STICK_DEAD_ZONE else DPAD_DEAD_ZONE) return Dpad.NEUTRAL
        // Clockwise from up, in eighths of a turn.
        val turn = atan2(x, -y) / (PI.toFloat() / 4)
        return Dpad.entries[Math.floorMod(turn.roundToInt(), 8)]
    }

    private companion object {
        const val DPAD_DEAD_ZONE = 0.2f

        /** For a D-pad that's used as a joystick. A thumb that only rests there moves a little too. */
        const val STICK_DEAD_ZONE = 0.25f

        /** How much of each half of a linear trigger is its end, or a thumb would hardly get to 1. */
        const val PULL_ENDS = 0.2f

        /** Below this, a trigger left its end, and getting there is felt again. A thumb always trembles a bit. */
        const val END_LEFT = 0.85f

        /** Touched is never the same as let go. */
        const val LEAST_PULL = 0.01f

        /** Leaves out buttons like Start, which are easily hit by accident. */
        val SLIDE_GROUPS = listOf(
            listOf(Button.A, Button.B, Button.X, Button.Y).map { Action.Press(it) },
            listOf(Action.Trigger(left = true), Action.Press(Button.LB)),
            listOf(Action.Press(Button.RB), Action.Trigger(left = false)),
            Action.ARROWS,
        )
    }
}
