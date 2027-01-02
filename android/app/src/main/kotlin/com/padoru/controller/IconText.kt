package com.padoru.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.Spannable
import android.text.SpannableString
import android.text.style.ReplacementSpan
import com.padoru.core.Help

/** With the icons drawn in place of their names in brackets. */
fun withIcons(context: Context, text: String) = SpannableString(text).apply {
    val side = (20 * context.resources.displayMetrics.density).toInt()
    for (found in Help.ICON.findAll(text)) {
        val id = context.resources.getIdentifier("ic_" + found.groupValues[1], "drawable", context.resources.getResourcePackageName(R.drawable.ic_save))
        val icon = (if (id == 0) null else context.getDrawable(id)) ?: continue
        icon.setBounds(0, 0, side, side)
        icon.setTint(context.getColor(R.color.text))
        setSpan(MiddleIcon(icon), found.range.first, found.range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** In the middle of its line, which Android's own span only knows since Android 10. */
private class MiddleIcon(private val icon: Drawable) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, metrics: Paint.FontMetricsInt?) = icon.bounds.width()

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val font = paint.fontMetrics
        canvas.save()
        canvas.translate(x, y + (font.ascent + font.descent - icon.bounds.height()) / 2)
        icon.draw(canvas)
        canvas.restore()
    }
}
