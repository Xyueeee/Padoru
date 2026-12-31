package com.padoru.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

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
    }
}
