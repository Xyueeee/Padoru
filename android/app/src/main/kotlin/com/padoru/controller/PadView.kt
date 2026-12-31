package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.padoru.core.Action
import com.padoru.core.Button
import com.padoru.core.Control
import com.padoru.core.Dpad
import com.padoru.core.Flash
import com.padoru.core.GamepadState
import com.padoru.core.PadLayout
import com.padoru.core.Profile
import com.padoru.core.TouchMapper

/** Draws the controller and reports every change in what's being pressed. */
@SuppressLint("ViewConstructor")
class PadView(context: Context, profile: Profile, private val onChange: (GamepadState) -> Unit) : View(context) {

    /** What's drawn and touched. Changing it lets go of everything. */
    var profile = profile
        set(value) {
            if (field == value) return
            field = value
            rebuildLayout()
        }

    private var layout = PadLayout(emptyList())
    private var mapper = TouchMapper(layout)
    private var state = GamepadState()
    private var insetLeft = 0
    private var insetRight = 0

    /** Something that lights up while it's pressed. */
    private class Lamp {
        private val flash = Flash()
        private var presses = 0
        private var isDown = false
        val isSettled get() = flash.isSettled

        fun set(isDown: Boolean) {
            if (isDown && !this.isDown) presses++
            this.isDown = isDown
        }

        /** Call this once for every picture. */
        fun isLit(now: Long) = flash.update(isDown, presses, now).also { presses = 0 }
    }

    private val buttons = Button.entries.associateWith { Lamp() }
    private val leftTrigger = Lamp()
    private val rightTrigger = Lamp()
    private val arms = DPAD_ARMS.map { Lamp() }
    private val lamps = buttons.values + leftTrigger + rightTrigger + arms

    private val background = context.getColor(R.color.background)
    private val label = context.getColor(R.color.text)
    private val ring = context.getColor(R.color.ring)
    private val icons = Icons(context)
    private val cross = Path()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = MEDIUM
    }

    /** Lets go of everything, for when the app loses the screen mid-press. */
    fun releaseAll() {
        mapper.cancel()
        update()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val left = insets.displayCutout?.safeInsetLeft ?: 0
        val right = insets.displayCutout?.safeInsetRight ?: 0
        // Also called when Android's bars show up mid-game. A new layout lets go of everything.
        if (left != insetLeft || right != insetRight) {
            insetLeft = left
            insetRight = right
            rebuildLayout()
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        rebuildLayout()
        // Stops a thumb near the edge from triggering the back gesture mid-game.
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    private fun rebuildLayout() {
        if (width == 0 || height == 0) return
        val usableWidth = (width - insetLeft - insetRight).toFloat()
        layout = profile.layout(insetLeft.toFloat(), 0f, usableWidth, height.toFloat())
        mapper = TouchMapper(layout)
        outline.strokeWidth = Profile.unit(usableWidth, height.toFloat()) / 2
        update()
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // Get touches as they happen instead of batched once per frame.
                if (event.actionMasked == MotionEvent.ACTION_DOWN) requestUnbufferedDispatch(event)
                mapper.down(event.getPointerId(index), event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_MOVE ->
                for (i in 0 until event.pointerCount) mapper.move(event.getPointerId(i), event.getX(i), event.getY(i))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> mapper.up(event.getPointerId(index))
            MotionEvent.ACTION_CANCEL -> mapper.cancel()
        }
        update()
        return true
    }

    private fun update() {
        val new = mapper.state
        if (new == state) return
        val pressed = (new.buttons - state.buttons).isNotEmpty() ||
            (new.dpad != state.dpad && new.dpad != Dpad.NEUTRAL) ||
            new.leftTrigger > state.leftTrigger || new.rightTrigger > state.rightTrigger
        state = new
        onChange(new)
        for ((button, lamp) in buttons) lamp.set(button in new.buttons)
        leftTrigger.set(new.leftTrigger > 0)
        rightTrigger.set(new.rightTrigger > 0)
        for ((arm, lamp) in DPAD_ARMS.zip(arms)) lamp.set(new.dpad in arm.third)
        if (pressed) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        for (control in layout.controls) {
            when (val action = control.action) {
                is Action.Press -> drawButton(canvas, control, action.button, buttons.getValue(action.button).isLit(now))
                is Action.Trigger -> {
                    val isLit = (if (action.left) leftTrigger else rightTrigger).isLit(now)
                    drawShape(canvas, control, isLit)
                    drawName(canvas, control, if (action.left) "LT" else "RT", BAR_TEXT, isLit)
                }
                is Action.Stick ->
                    if (action.left) drawStick(canvas, control, state.leftX, state.leftY)
                    else drawStick(canvas, control, state.rightX, state.rightY)
                Action.DirectionPad -> drawDpad(canvas, control, now)
            }
        }
        if (lamps.any { !it.isSettled }) postInvalidateOnAnimation()
    }

    private fun drawButton(canvas: Canvas, c: Control, button: Button, isLit: Boolean) {
        drawShape(canvas, c, isLit)
        val color = if (isLit) background else label
        when (button) {
            Button.BACK -> icons.draw(canvas, R.drawable.ic_view, c.cx, c.cy, c.halfHeight * 1.15f, color)
            Button.START -> icons.draw(canvas, R.drawable.ic_menu, c.cx, c.cy, c.halfHeight * 1.15f, color)
            Button.GUIDE -> icons.draw(canvas, R.drawable.ic_home, c.cx, c.cy, c.halfHeight * 1.3f, color)
            Button.LS -> drawName(canvas, c, "L3", BAR_TEXT, isLit)
            Button.RS -> drawName(canvas, c, "R3", BAR_TEXT, isLit)
            else -> drawName(canvas, c, button.name, if (c.round) ROUND_TEXT else BAR_TEXT, isLit)
        }
    }

    private fun drawShape(canvas: Canvas, c: Control, isLit: Boolean) {
        fill.color = label
        outline.color = if (isLit) label else ring
        for (paint in if (isLit) listOf(fill, outline) else listOf(outline)) {
            if (c.round) canvas.drawCircle(c.cx, c.cy, c.halfWidth, paint)
            else canvas.drawRoundRect(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, c.halfHeight, c.halfHeight, paint)
        }
    }

    private fun drawName(canvas: Canvas, c: Control, name: String, size: Float, isLit: Boolean) {
        text.color = if (isLit) background else label
        text.textSize = c.halfHeight * size
        canvas.drawText(name, c.cx, c.cy - (text.ascent() + text.descent()) / 2, text)
    }

    private fun drawStick(canvas: Canvas, c: Control, x: Float, y: Float) {
        outline.color = ring
        canvas.drawCircle(c.cx, c.cy, c.halfWidth, outline)
        val knob = c.halfWidth * 0.52f
        val travel = c.halfWidth - knob
        fill.color = background
        canvas.drawCircle(c.cx + x * travel, c.cy + y * travel, knob, fill)
        canvas.drawCircle(c.cx + x * travel, c.cy + y * travel, knob, outline)
    }

    private fun drawDpad(canvas: Canvas, c: Control, now: Long) {
        val half = c.halfWidth * 0.33f
        val end = c.halfWidth * 0.86f
        fill.color = label
        for ((arm, lamp) in DPAD_ARMS.zip(arms)) {
            if (!lamp.isLit(now)) continue
            val (x, y) = arm
            val middle = (half + end) / 2
            val length = (end - half) / 2
            val halfX = if (x == 0f) half else length
            val halfY = if (y == 0f) half else length
            canvas.drawRect(c.cx + x * middle - halfX, c.cy + y * middle - halfY, c.cx + x * middle + halfX, c.cy + y * middle + halfY, fill)
        }
        cross.rewind()
        cross.moveTo(c.cx - half, c.cy - end)
        for ((x, y) in listOf(half to -end, half to -half, end to -half, end to half, half to half, half to end, -half to end, -half to half, -end to half, -end to -half, -half to -half))
            cross.lineTo(c.cx + x, c.cy + y)
        cross.close()
        outline.color = ring
        canvas.drawPath(cross, outline)
    }

    private companion object {
        // How large the letters are, compared to half of the control's height.
        const val ROUND_TEXT = 0.85f
        const val BAR_TEXT = 0.73f

        val DPAD_ARMS = listOf(
            Triple(0f, -1f, setOf(Dpad.UP_LEFT, Dpad.UP, Dpad.UP_RIGHT)),
            Triple(1f, 0f, setOf(Dpad.UP_RIGHT, Dpad.RIGHT, Dpad.DOWN_RIGHT)),
            Triple(0f, 1f, setOf(Dpad.DOWN_RIGHT, Dpad.DOWN, Dpad.DOWN_LEFT)),
            Triple(-1f, 0f, setOf(Dpad.DOWN_LEFT, Dpad.LEFT, Dpad.UP_LEFT)),
        )
    }
}
