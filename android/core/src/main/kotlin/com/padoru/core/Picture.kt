package com.padoru.core

import java.security.MessageDigest

/** How a picture fits into what it's on, before it's moved. */
enum class Fit {
    /** All of the button is covered, and what's too much is cut off. */
    FILL,

    /** All of the picture is seen. */
    FIT,

    /** Both, but it loses its proportions. */
    STRETCH,
}

data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

/**
 * A picture and which part of it is seen. Nothing here depends on the size of the button, so the same can be on many.
 *
 * @property id See [idOf].
 * @property zoom How much larger it is than [fit] alone makes it.
 * @property x From -1 for its left edge to 1 for its right one. 0 is its middle. The same for [y].
 * @property rest What's seen where the picture isn't, as a colour. Null is see-through for a button, and black behind all of them.
 *   It never depends on whether the app is dark, or a layout would change with it.
 */
data class Picture(val id: String, val fit: Fit = Fit.FILL, val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f, val rest: Int? = null) {

    /** Where all of it is if what's in [frame] is seen. */
    fun on(frame: Box, width: Float, height: Float): Box {
        val across = frame.width / width
        val down = frame.height / height
        val both = if (fit == Fit.FILL) maxOf(across, down) else minOf(across, down)
        val w = width * (if (fit == Fit.STRETCH) across else both) * zoom
        val h = height * (if (fit == Fit.STRETCH) down else both) * zoom
        val left = frame.left - (w - frame.width) * (x + 1) / 2
        val top = frame.top - (h - frame.height) * (y + 1) / 2
        return Box(left, top, left + w, top + h)
    }

    /** As if a finger on it moved that far. It never leaves the frame empty if it's large enough to cover it. */
    fun moved(dx: Float, dy: Float, frame: Box, width: Float, height: Float): Picture {
        val now = on(frame, width, height)
        fun part(at: Float, by: Float, room: Float) = if (room in -1f..1f) at else (at - 2 * by / room).coerceIn(-1f, 1f)
        return copy(x = part(x, dx, now.width - frame.width), y = part(y, dy, now.height - frame.height))
    }

    /** What's in the middle stays there, as far as there's enough of it. */
    fun zoomed(to: Float, frame: Box, width: Float, height: Float): Picture {
        val now = on(frame, width, height)
        val new = copy(zoom = to.coerceIn(ZOOMS))
        val then = new.on(frame, width, height)
        fun part(at: Float, size: Float, sizeThen: Float, room: Float): Float {
            // It just became smaller than what it's on, or larger. All of it is there, so there's no part to stay at.
            if ((size - room) * (sizeThen - room) <= 0) return 0f
            val left = (size - room) * (at + 1) / 2
            val leftThen = (left + room / 2) / size * sizeThen - room / 2
            return if (sizeThen - room in -1f..1f) at else (2 * leftThen / (sizeThen - room) - 1).coerceIn(-1f, 1f)
        }
        return new.copy(x = part(x, now.width, then.width, frame.width), y = part(y, now.height, then.height, frame.height))
    }

    companion object {
        val ZOOMS = 0.2f..5f

        /** Of its file. */
        const val MOST_BYTES = 2 * 1024 * 1024

        /** By what's in the file, so that the same one is only kept once, and a wrong one can't take its place. */
        fun idOf(file: ByteArray) = MessageDigest.getInstance("SHA-256").digest(file).toHex().take(32)
    }
}
