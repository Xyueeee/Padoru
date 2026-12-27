package com.padoru.core

/** Order matters: the ordinal is the button's bit in the HID report. */
enum class Button { A, B, X, Y, LB, RB, BACK, START, LS, RS, GUIDE }

/** Order matters: the first eight ordinals are the HID hat switch values, clockwise from up. */
enum class Dpad { UP, UP_RIGHT, RIGHT, DOWN_RIGHT, DOWN, DOWN_LEFT, LEFT, UP_LEFT, NEUTRAL }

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
