package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.padoru.core.Point
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Where a stick goes in one step of a macro, in a circle, or how far a trigger is pulled, in a bar. The chosen place can be dragged.
 *
 * @param onDrag The new place. Up is -1, as in [Point].
 */
@SuppressLint("ViewConstructor")
class PointView(context: Context, private val onDrag: (Float, Float) -> Unit, private val onRelease: () -> Unit) : View(context) {
    private val dp = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = context.getColor(R.color.ring)
    private val faint = context.getColor(R.color.line)
    private val text = context.getColor(R.color.text)
    private var points = emptyList<Point>()
    private var chosen = 0
    private var isTrigger = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO // The numbers say the same.
    }

    fun show(points: List<Point>, chosen: Int, isTrigger: Boolean) {
        this.points = points
        this.chosen = chosen
        this.isTrigger = isTrigger
        invalidate()
    }

    private val radius get() = min(width, height) * 0.36f
    private val halfWidth get() = radius * 0.3f

    private fun xOf(it: Point) = width / 2f + if (isTrigger) 0f else it.x * radius
    private fun yOf(it: Point) = height / 2f + if (isTrigger) radius - 2 * radius * it.x else it.y * radius

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val dot = 11 * dp
        line.strokeWidth = 1.5f * dp
        line.color = faint
        if (!isTrigger) {
            canvas.drawLine(x - radius, y, x + radius, y, line)
            canvas.drawLine(x, y - radius, x, y + radius, line)
        }
        line.color = ring
        if (isTrigger) canvas.drawRoundRect(x - halfWidth, y - radius - dot, x + halfWidth, y + radius + dot, halfWidth, halfWidth, line) else canvas.drawCircle(x, y, radius, line)
        for ((one, next) in points.zipWithNext()) if (next.glides) canvas.drawLine(xOf(one), yOf(one), xOf(next), yOf(next), line)
        fill.color = ring
        if (points.size <= MOST_DOTS) for (it in points) canvas.drawCircle(xOf(it), yOf(it), 3 * dp, fill)
        fill.color = text
        points.getOrNull(chosen)?.let { canvas.drawCircle(xOf(it), yOf(it), dot, fill) }
    }

    @SuppressLint("ClickableViewAccessibility") // There's nothing to click, only to drag.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent.requestDisallowInterceptTouchEvent(true)
                if (isTrigger) onDrag(round((height / 2f + radius - event.y) / (2 * radius)), 0f)
                else {
                    val x = (event.x - width / 2f) / radius
                    val y = (event.y - height / 2f) / radius
                    val far = max(1f, hypot(x, y)) // A real stick can't leave its circle either.
                    onDrag(round(x / far), round(y / far))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onRelease()
        }
        return true
    }

    /** As exact as the numbers next to it. */
    private fun round(it: Float) = Math.round(it * 100) / 100f

    private companion object {
        /** More than that, as in a recording, would only hide the way it goes. */
        const val MOST_DOTS = 20
    }
}
