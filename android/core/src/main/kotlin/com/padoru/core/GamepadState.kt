package com.padoru.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sin

/** Order matters: the ordinal is the button's bit in the HID report. */
enum class Button { A, B, X, Y, LB, RB, BACK, START, LS, RS, GUIDE }

/** Order matters: the first eight ordinals are the HID hat switch values, clockwise from up. */
enum class Dpad {
    UP, UP_RIGHT, RIGHT, DOWN_RIGHT, DOWN, DOWN_LEFT, LEFT, UP_LEFT, NEUTRAL;

    /** As a stick that's tilted all the way there, with +y pointing down. */
    val x: Float get() = if (this == NEUTRAL || this == UP || this == DOWN) 0f else sin(ordinal * PI / 4).toFloat()
    val y: Float get() = if (this == NEUTRAL || this == LEFT || this == RIGHT) 0f else -cos(ordinal * PI / 4).toFloat()

    /** The one or two of [UP], [RIGHT], [DOWN] and [LEFT] that it's made of. */
    val arrows: Set<Dpad> get() = setOf(UP, RIGHT, DOWN, LEFT).filter { it.x * x + it.y * y > 0.5f }.toSet()

    companion object {
        /** All of these [arrows] at once. Opposite ones cancel each other, as games expect it. */
        fun of(arrows: Set<Dpad>): Dpad {
            fun way(to: Dpad, back: Dpad) = (if (to in arrows) 1f else 0f) - (if (back in arrows) 1f else 0f)
            return entries.first { sign(it.x) == way(RIGHT, LEFT) && sign(it.y) == way(DOWN, UP) }
        }
    }
}

/** Everything the controller is doing right now. Stick axes are -1..1 with +y pointing down; triggers are 0..1. */
data class GamepadState(
    val buttons: Set<Button> = emptySet(),
    val dpad: Dpad = Dpad.NEUTRAL,
    val leftX: Float = 0f,
    val leftY: Float = 0f,
    val rightX: Float = 0f,
    val rightY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
)

/** Everything that's pressed or pushed, one by one. Each can have turbo on its own. */
internal val GamepadState.parts: List<Action>
    get() = buildList {
        for (button in buttons) add(Action.Press(button))
        if (leftTrigger > 0) add(Action.Trigger(left = true))
        if (rightTrigger > 0) add(Action.Trigger(left = false))
        for (to in dpad.arrows) add(Action.Arrow(to))
        if (leftX != 0f || leftY != 0f) add(Action.Stick(left = true))
        if (rightX != 0f || rightY != 0f) add(Action.Stick(left = false))
    }

/** Without one of its [parts]. */
internal fun GamepadState.without(part: Action): GamepadState = when (part) {
    is Action.Press -> copy(buttons = buttons - part.button)
    is Action.Trigger -> if (part.left) copy(leftTrigger = 0f) else copy(rightTrigger = 0f)
    is Action.Arrow -> copy(dpad = Dpad.of(dpad.arrows - part.to))
    is Action.Stick -> if (part.left) copy(leftX = 0f, leftY = 0f) else copy(rightX = 0f, rightY = 0f)
    Action.DirectionPad, is Action.Extra, Action.Turbo -> this
}

/** With one of the [parts] as it is in [from]. */
internal fun GamepadState.withPart(part: Action, from: GamepadState): GamepadState = when (part) {
    is Action.Trigger -> with(part, if (part.left) from.leftTrigger else from.rightTrigger)
    is Action.Stick -> if (part.left) copy(leftX = from.leftX, leftY = from.leftY) else copy(rightX = from.rightX, rightY = from.rightY)
    else -> with(part)
}

/** With [action] pressed too. Triggers go as far as [value], and the rest isn't pressed like this. */
fun GamepadState.with(action: Action, value: Float = 1f): GamepadState = when (action) {
    is Action.Press -> copy(buttons = buttons + action.button)
    is Action.Trigger -> if (action.left) copy(leftTrigger = max(value, leftTrigger)) else copy(rightTrigger = max(value, rightTrigger))
    is Action.Arrow -> copy(dpad = Dpad.of(dpad.arrows + action.to))
    is Action.Stick, Action.DirectionPad, is Action.Extra, Action.Turbo -> this
}
