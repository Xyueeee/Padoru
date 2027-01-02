package com.padoru.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.padoru.core.Area
import com.padoru.core.Profile

/** Shows that this is the editor: lines to place buttons by, the same on both sides of the middle, and its name. See-through, so that they also work on a picture. */
class GridView(context: Context) : View(context) {
    private val line = Paint().apply { strokeWidth = resources.displayMetrics.density.coerceAtLeast(1f) }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = WORDS_DP * resources.displayMetrics.density
        textAlign = Paint.Align.CENTER
        typeface = MEDIUM
    }
    private val name = context.getString(R.string.editor_mode)

    /** Without its opacity. */
    var color = context.getColor(R.color.text) and 0xFFFFFF
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** For lines next to those, as a picture can be dark in one place and light in another. */
    var edge: Int? = null
        set(value) {
            if (field == value) return
            field = value
            if (value == null) words.clearShadowLayer() else words.setShadowLayer(2 * resources.displayMetrics.density, 0f, 0f, value or (0xFF shl 24))
            invalidate()
        }

    /** The middle is that of what the camera leaves free, as for the buttons. */
    var area = Area(0f, 0f)
        set(value) {
            field = value
            invalidate()
        }

    /** With some room on both sides. */
    val wordsWidth get() = words.measureText(name) + 2 * words.textSize
    val wordsHeight get() = words.textSize * 2

    /** The middle of the name, in [area]. */
    var wordsX = 0f
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        if (area.width <= 0 || area.height <= 0) return
        edge?.let { draw(canvas, it, line.strokeWidth) }
        draw(canvas, color, 0f)
        words.color = color or WORDS
        canvas.drawText(name, area.before + wordsX, height - words.textSize, words)
    }

    private fun draw(canvas: Canvas, color: Int, by: Float) {
        val step = STEP * Profile.unit(area.width, area.height)
        val x = area.before + area.width / 2 + by
        val y = area.height / 2 + by
        line.color = color or FAINT
        for (i in 1..(maxOf(width, height) / step).toInt()) for (at in listOf(-i * step, i * step)) {
            canvas.drawLine(x + at, 0f, x + at, height.toFloat(), line)
            canvas.drawLine(0f, y + at, width.toFloat(), y + at, line)
        }
        line.color = color or CLEAR
        canvas.drawLine(x, 0f, x, height.toFloat(), line)
        canvas.drawLine(0f, y, width.toFloat(), y, line)
    }

    private companion object {
        /** In layout units. */
        const val STEP = 10f
        const val FAINT = 0x2B shl 24
        const val CLEAR = 0x59 shl 24
        const val WORDS = 0xA0 shl 24
        const val WORDS_DP = 13f
    }
}
