package com.padoru.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

sealed interface Action {
    data class Press(val button: Button) : Action
    data class Trigger(val left: Boolean) : Action
    data class Stick(val left: Boolean) : Action
    data object DirectionPad : Action
}

/** One on-screen control, in pixels. */
data class Control(
    val action: Action,
    val cx: Float,
    val cy: Float,
    val halfWidth: Float,
    val halfHeight: Float,
    val round: Boolean,
) {
    /** Distance from the centre, where 1 is the control's edge. */
    fun distance(x: Float, y: Float): Float {
        val dx = abs(x - cx) / halfWidth
        val dy = abs(y - cy) / halfHeight
        return if (round) hypot(dx, dy) else max(dx, dy)
    }
}

class PadLayout(val controls: List<Control>) {
    /** The closest control to a touch. Thumbs are imprecise, so slightly missing still counts. */
    fun hit(x: Float, y: Float): Control? =
        controls.minByOrNull { it.distance(x, y) }?.takeIf { it.distance(x, y) <= TOUCH_SLOP }

    companion object {
        private const val TOUCH_SLOP = 1.3f

        // Design size in layout units. Wider screens get more space in the middle.
        private const val HEIGHT = 100f
        private const val MIN_WIDTH = 178f

        fun create(left: Float, top: Float, width: Float, height: Float): PadLayout {
            val unit = min(height / HEIGHT, width / MIN_WIDTH)
            val w = width / unit
            // On squarer screens, sit at the bottom where thumbs reach.
            val yOffset = height / unit - HEIGHT

            fun control(action: Action, x: Float, y: Float, hw: Float, hh: Float = hw, round: Boolean = true) =
                Control(action, left + x * unit, top + (y + yOffset) * unit, hw * unit, hh * unit, round)

            fun press(button: Button, x: Float, y: Float, radius: Float) = control(Action.Press(button), x, y, radius)

            val faceX = w - 28f
            val faceY = 46f
            return PadLayout(
                listOf(
                    control(Action.Trigger(left = true), 17f, 12f, 13f, 7.5f, round = false),
                    control(Action.Press(Button.LB), 46f, 12f, 13f, 7.5f, round = false),
                    control(Action.Press(Button.RB), w - 46f, 12f, 13f, 7.5f, round = false),
                    control(Action.Trigger(left = false), w - 17f, 12f, 13f, 7.5f, round = false),
                    control(Action.Stick(left = true), 28f, 46f, 18f),
                    control(Action.DirectionPad, 54f, 80f, 16f),
                    control(Action.Stick(left = false), w - 54f, 80f, 16f),
                    press(Button.Y, faceX, faceY - 12f, 7.5f),
                    press(Button.B, faceX + 12f, faceY, 7.5f),
                    press(Button.A, faceX, faceY + 12f, 7.5f),
                    press(Button.X, faceX - 12f, faceY, 7.5f),
                    press(Button.LS, 14f, 85f, 7f),
                    press(Button.RS, w - 14f, 85f, 7f),
                    press(Button.BACK, w / 2 - 15f, 44f, 5f),
                    press(Button.GUIDE, w / 2, 44f, 6f),
                    press(Button.START, w / 2 + 15f, 44f, 5f),
                ),
            )
        }
    }
}
