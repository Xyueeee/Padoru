package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import com.padoru.core.Action
import com.padoru.core.Block
import com.padoru.core.Macro
import com.padoru.core.Placed
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * A macro over time: one line for each button, with a bar for as long as it's pressed. It's dragged below a marker that stays in
 * place, as in a video editor, and zoomed with two fingers.
 *
 * @param onMove Called when the marker is at another moment, in milliseconds.
 * @param onPlay Called when it starts or stops playing.
 * @param onTap Called with the block whose bar was tapped. The list beside it has the same, so a screen reader doesn't need this.
 */
@SuppressLint("ViewConstructor")
class TimelineView(context: Context, private val onMove: (Int) -> Unit, private val onPlay: () -> Unit, private val onTap: (Int) -> Unit) : View(context) {
    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val fastest = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()
    private val slowest = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = MEDIUM
        fontFeatureSettings = "tnum" // Or the time would jump while it plays.
    }
    private val strong = context.getColor(R.color.text)
    private val soft = context.getColor(R.color.soft)
    private val ring = context.getColor(R.color.ring)
    private val faint = context.getColor(R.color.line)
    private var macro = Macro("", "", emptyList())

    /** The name of each button, in the order of the lines. */
    private var names = emptyMap<Action, String>()
    private var rows = emptyMap<Action, Int>()
    private var namesWidth = 0f
    private var chosen: Int? = null

    /** What the marker is at. */
    private var place = 0f
    val atMs get() = place.toInt()

    /** When the start would have been. Null if it isn't playing. */
    private var beganMs: Long? = null
    private val next = Runnable(::goOn)
    val isPlaying get() = beganMs != null

    /** Compared to how it's shown at first. */
    private var zoom = 1f
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val least = min(usualPerMs, room / macro.lengthMs.coerceAtLeast(1))
            zoom = (zoom * detector.scaleFactor).coerceIn(least / usualPerMs, MOST_DP * dp / 1000 / usualPerMs)
            invalidate()
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    /** How far the lines are on their way from their usual height (0) to one that has room for all of them (1). */
    private var squeeze = 0f

    /** How far down the lines are. */
    private var top = 0f
    private val fling = OverScroller(context)
    private var speed: VelocityTracker? = null
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var isDragged = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** @param chosen Which block to go to and point out. */
    fun show(macro: Macro, chosen: Int?) {
        val isOther = chosen != this.chosen || macro.blocks != this.macro.blocks
        this.macro = macro
        this.chosen = chosen
        if (isOther) {
            names = macro.steps.map { it.control }.distinct().associateWith(context::nameOf)
            rows = names.keys.withIndex().associate { (i, it) -> it to i }
            words.textSize = NAME_DP * dp
            namesWidth = names.values.maxOfOrNull(words::measureText)?.plus(12 * dp) ?: 0f
            bringIntoView()
        }
        invalidate()
    }

    /** From where the marker is, or from the start if that's the end. */
    fun play() {
        if (isPlaying) return
        if (atMs >= macro.lengthMs) goTo(0f)
        beganMs = SystemClock.uptimeMillis() - atMs
        removeCallbacks(next)
        onPlay()
        goOn()
    }

    fun pause() {
        if (!isPlaying) return
        beganMs = null
        removeCallbacks(next)
        postOnAnimation(next)
        onPlay()
    }

    /** Back to the start. */
    fun stop() {
        pause()
        goTo(0f)
        top = 0f
        onMove(atMs)
    }

    private fun goOn() {
        val goal = if (isPlaying) 1f else 0f
        squeeze = if (abs(goal - squeeze) < 0.01f) goal else squeeze + (goal - squeeze) * EASE
        showLines()
        invalidate()
        val began = beganMs ?: return if (squeeze > 0) postOnAnimation(next) else Unit
        val now = (SystemClock.uptimeMillis() - began).coerceAtMost(macro.lengthMs.toLong())
        goTo(now.toFloat())
        onMove(atMs)
        if (now >= macro.lengthMs) pause() else postOnAnimation(next)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pause()
        removeCallbacks(next)
        squeeze = 0f
    }

    /** For another macro. */
    fun reset() {
        pause()
        zoom = 1f
        place = 0f
        top = 0f
        chosen = null
    }

    private fun goTo(ms: Float) {
        fling.forceFinished(true)
        place = ms
        invalidate()
    }

    /** Goes up and down to those with something to see, a moment before. */
    private fun showLines() {
        fun until(ms: Float) = macro.placed.filter { it.step.startMs <= ms && it.step.endMs > place }.map { rows.getValue(it.step.control) }
        val room = height - HEAD_DP * dp
        // What's pressed now matters more, if there isn't room for both.
        val lines = until(place + AHEAD_MS).let { soon -> if (soon.isNotEmpty() && (soon.max() + 1 - soon.min()) * rowHeight > room) until(place).ifEmpty { soon } else soon }
        if (lines.isEmpty()) return
        val goal = min(max(top, (lines.max() + 1) * rowHeight - room), lines.min() * rowHeight)
        top += (goal - top) * EASE
        limit()
    }

    private val left get() = max(TIMES_DP * dp, min(namesWidth, width * 0.3f))
    private val room get() = (width - left).coerceAtLeast(1f)
    private val markX get() = left + room * MARK_AT

    /** What's after the marker is all of it at first, unless short presses would be too small to see, or a short macro would look long. */
    private val usualPerMs get() = (room * (1 - MARK_AT) / macro.lengthMs.coerceAtLeast(1)).coerceIn(LEAST_DP * dp / 1000, MOST_DP * dp / 1000)
    private val perMs get() = usualPerMs * zoom
    private val rowHeight: Float get() {
        val share = (height - HEAD_DP * dp) / names.size.coerceAtLeast(1)
        val usual = share.coerceIn(LOWEST_DP * dp, HIGHEST_DP * dp)
        return usual + (share.coerceIn(TIGHTEST_DP * dp, usual) - usual) * squeeze
    }

    private fun xOf(ms: Int) = markX + (ms - place) * perMs

    private fun limit() {
        place = place.coerceIn(0f, macro.lengthMs.toFloat())
        top = top.coerceIn(0f, max(0f, HEAD_DP * dp + names.size * rowHeight - height))
    }

    private fun bringIntoView() {
        if (height > 0) {
            chosen?.let(macro.startsMs::getOrNull)?.let { goTo(it.toFloat()) }
            val row = (chosen?.let(macro.blocks::getOrNull) as? Block.Controlling)?.let { rows[it.control] }
            if (row != null) top = top.coerceIn(min((row + 1) * rowHeight + HEAD_DP * dp - height, row * rowHeight), row * rowHeight)
        }
        limit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = bringIntoView()

    override fun onDraw(canvas: Canvas) {
        if (macro.blocks.isEmpty()) return
        val head = HEAD_DP * dp
        val end = width.toFloat()
        val bottom = height.toFloat()
        canvas.save()
        canvas.clipRect(left, 0f, end, bottom)
        drawTimes(canvas, head)
        canvas.clipRect(left, head, end, bottom)
        val block = chosen?.let(macro.blocks::getOrNull)
        if (block is Block.Wait) {
            fill.color = faint
            val start = xOf(macro.startsMs[chosen!!])
            canvas.drawRect(start, head, max(start + 2 * dp, start + block.ms * perMs), bottom, fill)
        }
        for (placed in macro.placed) drawBar(canvas, placed)
        canvas.restore()
        line.color = strong
        line.strokeWidth = 2 * dp
        canvas.drawLine(markX, head - 2 * dp, markX, bottom, line)
        words.color = strong
        words.textSize = TIME_DP * dp
        canvas.drawText(context.getString(R.string.time, seconds(atMs)), 0f, head - 6 * dp, words)
        canvas.clipRect(0f, head, left, bottom)
        words.textSize = min(NAME_DP * dp, rowHeight * 0.85f)
        for ((control, name) in names) {
            val y = head + (rows.getValue(control) + 0.5f) * rowHeight - top
            words.color = if (block is Block.Controlling && block.control == control) strong else soft
            canvas.drawText(name, 0f, y - (words.ascent() + words.descent()) / 2, words)
        }
    }

    private fun drawTimes(canvas: Canvas, head: Float) {
        line.color = faint
        line.strokeWidth = dp.coerceAtLeast(1f)
        words.color = soft
        words.textSize = TIME_DP * dp
        val every = EVERY_MS.find { it * perMs >= 56 * dp } ?: EVERY_MS.last()
        for (ms in 0..macro.lengthMs step every) {
            val x = xOf(ms)
            if (x < left - 56 * dp || x > width) continue
            canvas.drawLine(x, head, x, height.toFloat(), line)
            val time = timeOf(ms, every)
            if (x + words.measureText(time) <= width) canvas.drawText(time, x, head - 6 * dp, words)
        }
    }

    private fun timeOf(ms: Int, every: Int) = String.format(Locale.ROOT, if (every >= 1000) "%.0f s" else if (every >= 100) "%.1f s" else "%.2f s", ms / 1000f)

    private fun drawBar(canvas: Canvas, it: Placed) {
        val x = xOf(it.step.startMs)
        val end = max(x + 3 * dp, xOf(it.step.endMs) - dp) // With a gap, as the next press can follow right away.
        if (end < left || x > width) return
        val y = HEAD_DP * dp + (rows.getValue(it.step.control) + 0.5f) * rowHeight - top
        val half = rowHeight * 0.3f
        fill.color = if (it.from == chosen || it.to == chosen) strong else ring
        canvas.drawRoundRect(x, y - half, end, y + half, 3 * dp, 3 * dp, fill)
    }

    @SuppressLint("ClickableViewAccessibility") // The list beside it has the same.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        val speed = speed ?: VelocityTracker.obtain().also { speed = it }
        speed.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isDragged = !fling.isFinished // Then it's only to stop it.
                fling.forceFinished(true)
                startX = event.x
                startY = event.y
                hold(event, 0)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                isDragged = true
                hold(event, 0)
            }
            MotionEvent.ACTION_POINTER_UP -> hold(event, if (event.actionIndex == 0) 1 else 0) // The one that stays is somewhere else.
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - startX) > slop || abs(event.y - startY) > slop) isDragged = true
                if (isDragged && !pinch.isInProgress) moveBy(lastX - event.x, lastY - event.y)
                if (isDragged) hold(event, 0)
            }
            MotionEvent.ACTION_UP -> {
                speed.computeCurrentVelocity(1000, fastest)
                if (!isDragged) at(event.x, event.y)?.let { pause(); onTap(it.from) }
                else if (abs(speed.xVelocity) > slowest) {
                    fling.fling((place * perMs).toInt(), 0, -speed.xVelocity.toInt(), 0, 0, (macro.lengthMs * perMs).toInt(), 0, 0)
                    invalidate()
                }
                letGo()
            }
            MotionEvent.ACTION_CANCEL -> letGo()
        }
        return true
    }

    private fun hold(event: MotionEvent, finger: Int) {
        lastX = event.getX(finger)
        lastY = event.getY(finger)
    }

    private fun letGo() {
        speed?.recycle()
        speed = null
    }

    private fun moveBy(x: Float, y: Float) {
        pause()
        place += x / perMs
        top += y
        limit()
        invalidate()
        onMove(atMs)
    }

    override fun computeScroll() {
        if (!fling.computeScrollOffset()) return
        val ms = fling.currX / perMs
        post { if (!fling.isFinished || ms != place) moveBy((ms - place) * perMs, 0f) } // Not while it's being drawn.
        postInvalidateOnAnimation()
    }

    /** The bar that's closest, as most are smaller than a finger. */
    private fun at(x: Float, y: Float): Placed? {
        val row = (y - HEAD_DP * dp + top) / rowHeight - 0.5f
        fun distance(it: Placed) = hypot(max(0f, max(xOf(it.step.startMs) - x, x - xOf(it.step.endMs))), (rows.getValue(it.step.control) - row) * rowHeight)
        return macro.placed.minByOrNull(::distance)?.takeIf { distance(it) <= 24 * dp }
    }

    private companion object {
        const val HEAD_DP = 22
        const val NAME_DP = 13
        const val TIME_DP = 11

        /** Room for the time at the marker. */
        const val TIMES_DP = 52

        /** How far right the marker is. There's more to see of what comes than of what was. */
        const val MARK_AT = 0.25f

        /** For one line. While it plays, more of them matter at once than can be tapped. */
        const val TIGHTEST_DP = 12
        const val LOWEST_DP = 24
        const val HIGHEST_DP = 40

        /** For one second. */
        const val LEAST_DP = 120
        const val MOST_DP = 1000

        /** How early a line comes into view, and how much of the way it goes with each frame. */
        const val AHEAD_MS = 500
        const val EASE = 0.15f

        /** What's between two times at the top. */
        val EVERY_MS = listOf(50, 100, 200, 500, 1000, 2000, 5000, 10_000, 20_000)
    }
}
