package com.padoru.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import com.padoru.core.Area
import com.padoru.core.LightsSize
import com.padoru.core.Profile
import com.padoru.core.Steering

/** A small drawing of a layout, so that two with the same name can be told apart. */
class PreviewView(context: Context) : View(context) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
        color = context.getColor(R.color.soft)
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = line.color }
    private var profile: Profile? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(new: Profile) {
        if (new == profile) return
        profile = new
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val profile = profile ?: return
        val edge = line.strokeWidth
        val area = Area(width - 2 * edge, height - 2 * edge)
        val unit = Profile.unit(area.width, area.height)
        val lights = profile.lights(area, LightsSize(28 * unit, 9 * unit, top = 7 * unit))
        for (i in -1..1) canvas.drawCircle(edge + lights.cx + i * 11 * unit, edge + lights.cy - 4 * unit, 2.5f * unit, dot)
        canvas.drawLine(edge + lights.cx - 14 * unit, edge + lights.cy + 5 * unit, edge + lights.cx + 14 * unit, edge + lights.cy + 5 * unit, line) // The message.
        val controls = profile.layout(edge, edge, area.width, area.height).controls
        if (controls.isEmpty()) canvas.drawRoundRect(edge, edge, width - edge, height - edge, 6 * edge, 6 * edge, line)
        for (c in controls) {
            if (c.usedAs == Steering.CROSS) {
                canvas.drawLine(c.cx - c.halfWidth, c.cy, c.cx + c.halfWidth, c.cy, line)
                canvas.drawLine(c.cx, c.cy - c.halfHeight, c.cx, c.cy + c.halfHeight, line)
            } else {
                val round = minOf(c.halfWidth, c.halfHeight)
                canvas.drawRoundRect(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, round, round, line)
            }
        }
    }
}
