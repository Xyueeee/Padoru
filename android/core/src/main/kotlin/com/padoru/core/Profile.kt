package com.padoru.core

import kotlin.math.min

enum class Anchor { LEFT, CENTER, RIGHT }

/**
 * Where a control is, in layout units. [x] is from the anchor: from the left edge, from the right edge, or right of the
 * middle. [y] is from the top of the design, which is [Profile.HEIGHT] high and sits at the bottom of the screen.
 */
data class Place(val anchor: Anchor, val x: Float, val y: Float, val halfWidth: Float, val halfHeight: Float = halfWidth, val round: Boolean = true)

data class Item(val action: Action, val place: Place, val isHidden: Boolean = false)

/** The ready-made layout that a profile started from. */
enum class Preset { STANDARD, CONTROLLER, FIGHTING, TABLET }

/** A controller as the user set it up. Each action is in [items] only once, so it also says which item is meant. */
data class Profile(val id: String, val name: String, val preset: Preset, val items: List<Item>) {

    /** Its controls on a screen of this size, in pixels. They always stay on it, also if they were placed on a wider one. */
    fun layout(left: Float, top: Float, width: Float, height: Float): PadLayout {
        val unit = unit(width, height)
        val w = width / unit
        // On squarer screens, sit at the bottom where thumbs reach.
        val above = height / unit - HEIGHT
        return PadLayout(
            items.filterNot { it.isHidden }.map { item ->
                val place = item.place
                val x = when (place.anchor) {
                    Anchor.LEFT -> place.x
                    Anchor.CENTER -> w / 2 + place.x
                    Anchor.RIGHT -> w - place.x
                }
                Control(
                    item.action,
                    left + within(x, place.halfWidth, w) * unit,
                    top + within(place.y + above, place.halfHeight, HEIGHT + above) * unit,
                    place.halfWidth * unit,
                    place.halfHeight * unit,
                    place.round,
                )
            },
        )
    }

    companion object {
        /** The design's size in layout units. Wider screens get more space in the middle. */
        const val HEIGHT = 100f
        const val MIN_WIDTH = 178f

        /** How many pixels a layout unit has on a screen of this size. */
        fun unit(width: Float, height: Float) = min(height / HEIGHT, width / MIN_WIDTH)

        private fun within(center: Float, half: Float, size: Float) = if (2 * half > size) size / 2 else center.coerceIn(half, size - half)
    }
}
