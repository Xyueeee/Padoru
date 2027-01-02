package com.padoru.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

/** Draws icons from the resources in any colour and size. */
class Icons(private val context: Context) {
    private val loaded = HashMap<Int, Drawable>()

    /** @param edge What's around it, to be seen on dark and on light. */
    fun draw(canvas: Canvas, icon: Int, cx: Float, cy: Float, size: Float, color: Int, edge: Int? = null) {
        if (edge != null) (size * 0.06f).coerceAtLeast(1.5f).let { by -> for (x in -1..1) for (y in -1..1) if (x != 0 || y != 0) draw(canvas, icon, cx + x * by, cy + y * by, size, edge) }
        val drawable = loaded.getOrPut(icon) { context.getDrawable(icon)!!.mutate() }
        val left = (cx - size / 2).roundToInt()
        val top = (cy - size / 2).roundToInt()
        drawable.setBounds(left, top, left + size.roundToInt(), top + size.roundToInt())
        drawable.setTint(color)
        drawable.draw(canvas)
    }
}
