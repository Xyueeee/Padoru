package com.padoru.core

import kotlin.math.sqrt

/** How the corners of a button that isn't a circle are. */
enum class Corners {
    /** As round as they can be. */
    FULL,
    SMALL,

    /** Round at the top and nearly straight at the bottom. */
    TOP,
}

/** @property ratio How wide it is for its height. */
enum class Shape(val ratio: Float, val corners: Corners = Corners.FULL) {
    CIRCLE(1f), PILL(1.75f), TRIGGER(0.75f, Corners.TOP), SQUARE(1f, Corners.SMALL), RECTANGLE(1.6f, Corners.SMALL);

    /** [place] in this shape, as large as it was, and not stretched any more. */
    fun of(place: Place): Place {
        val size = sqrt(place.halfWidth * place.halfHeight)
        return place.copy(halfWidth = size * sqrt(ratio), halfHeight = size / sqrt(ratio), round = this == CIRCLE, corners = corners)
    }

    companion object {
        fun of(round: Boolean, corners: Corners, halfWidth: Float, halfHeight: Float) = when {
            round -> CIRCLE
            corners == Corners.TOP -> TRIGGER
            corners == Corners.FULL -> PILL
            halfWidth / halfHeight in 0.8f..1.25f -> SQUARE
            else -> RECTANGLE
        }

        /** Those that make sense for [action]. Sticks and the D-pad only have their own. */
        fun all(action: Action): List<Shape> = when {
            action is Action.Stick || action == Action.DirectionPad -> emptyList()
            action is Action.Trigger || action == Action.Press(Button.LB) || action == Action.Press(Button.RB) -> listOf(PILL, TRIGGER, CIRCLE, SQUARE, RECTANGLE)
            else -> listOf(CIRCLE, PILL, SQUARE, RECTANGLE)
        }
    }
}

/** A ready-made look, to start from. */
enum class Style(val look: Look) {
    OUTLINE(Look(Design.OUTLINE, Letters.XBOX)),
    SOLID(Look(Design.SOLID, Letters.XBOX)),
    TESTER(Look(Design.TESTER, Letters.XBOX)),
    OUTLINE_XBOX(Look(Design.OUTLINE, Letters.XBOX, letterColor = Look.XBOX)),
    SOLID_XBOX(Look(Design.SOLID, Letters.XBOX, letterColor = Look.XBOX)),
    XBOX_FILLED(Look(Design.SOLID, Letters.XBOX, fill = Look.XBOX)),
    PLAYSTATION(Look(Design.OUTLINE, Letters.PLAYSTATION, letterColor = Look.PLAYSTATION)),
    NINTENDO(Look(Design.SOLID, Letters.NINTENDO));

    /** Whether it looks the same as another one on everything but A, B, X and Y. */
    val isForFace get() = look != Look(look.design, Letters.XBOX)

    companion object {
        /** Null if [look] was changed since. What isn't part of a design doesn't count. */
        fun of(look: Look): Style? {
            fun changed(seen: Map<Tone, Int>) = seen.filterValues { it != Look.FULL }
            val now = look.current.let { it.copy(fillSeen = changed(it.fillSeen), outlineSeen = changed(it.outlineSeen), letterSeen = changed(it.letterSeen), pressed = null, base = null, basePicture = null, baseSeen = emptyMap(), font = null, letterSize = null) }
            return entries.find { it.look == now }
        }

        /** @param hasFace Whether it's for A, B, X or Y, as only those have signs and colours of their own. */
        fun all(hasFace: Boolean) = entries.filter { hasFace || !it.isForFace }
    }
}
