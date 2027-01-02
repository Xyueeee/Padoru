package com.padoru.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

sealed interface Action {
    /** Whether it can have turbo. */
    val canRepeat get() = this != Turbo && this !is Extra

    /** What it has for [Item.turbo] until the user changes it: none for what's mostly held or only tapped now and then. */
    val usualTurbo: Int? get() = if (this in OFTEN || !canRepeat) null else com.padoru.core.Turbo.OFF

    data class Press(val button: Button) : Action
    data class Trigger(val left: Boolean) : Action
    data class Stick(val left: Boolean) : Action
    data object DirectionPad : Action

    /** One direction of the D-pad as a button of its own: [Dpad.UP], [Dpad.RIGHT], [Dpad.DOWN] or [Dpad.LEFT]. */
    data class Arrow(val to: Dpad) : Action

    /** One of the user's own keys, from 1 to [ExtraKey.MOST]. [Profile.extra] says what it does. */
    data class Extra(val number: Int) : Action

    /** Each tap turns turbo on or off. Without this one in the layout, it's always on. */
    data object Turbo : Action

    companion object {
        val ARROWS = listOf(Dpad.LEFT, Dpad.DOWN, Dpad.RIGHT, Dpad.UP).map(::Arrow)

        /** The buttons that games want to be pressed again and again. */
        val OFTEN = listOf(Button.A, Button.B, Button.X, Button.Y, Button.LB, Button.RB).map(::Press) + Trigger(left = true) + Trigger(left = false) + Press(Button.LS) + Press(Button.RS)

        /** What's either pressed or not, for macros. */
        val PRESSED = OFTEN + ARROWS + listOf(Button.BACK, Button.GUIDE, Button.START).map(::Press)
    }
}

/** How it's used if the user didn't choose anything else. Null for what can't be steered. */
val Action.ownSteering: Steering?
    get() = when (this) {
        is Action.Stick -> Steering.STICK
        Action.DirectionPad -> Steering.CROSS
        else -> null
    }

/** One on-screen control, in pixels. */
data class Control(
    val action: Action,
    val cx: Float,
    val cy: Float,
    val halfWidth: Float,
    val halfHeight: Float,
    val round: Boolean,
    val steering: Steering? = null,
    val full: Edge? = null,
    val press: Strength = Strength.OFF,
    val end: Strength = Strength.OFF,
    val turbo: Int? = null,
    val feelsTurbo: Boolean = false,
    val alwaysTurbo: Boolean = false,
    val look: Look = Look.USUAL,
    val corners: Corners = Corners.FULL,
) {
    val usedAs: Steering? get() = action.ownSteering?.let { steering ?: it }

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
