package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.padoru.core.Action
import com.padoru.core.Button
import com.padoru.core.Control
import com.padoru.core.Dpad
import com.padoru.core.GamepadState
import com.padoru.core.PadLayout
import com.padoru.core.TouchMapper

/** Draws the controller and reports every change in what's being pressed. */
@SuppressLint("ViewConstructor")
class PadView(context: Context, private val onChange: (GamepadState) -> Unit) : View(context) {

    private var layout = PadLayout(emptyList())
    private var mapper = TouchMapper(layout)
    private var state = GamepadState()
    private var insetLeft = 0
    private var insetRight = 0

    private val key = context.getColor(R.color.padoru_red)
    private val label = context.getColor(R.color.pad_label)
    private val line = context.getColor(R.color.pad_line)
    private val panel = context.getColor(R.color.pad_panel)
    private val pressedKey = context.getColor(R.color.pad_pressed)
    private val pressedLabel = context.getColor(R.color.pad_pressed_label)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * resources.displayMetrics.density
        color = line
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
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
        layout = PadLayout.create(insetLeft.toFloat(), 0f, usableWidth, height.toFloat())
        mapper = TouchMapper(layout)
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
        if (pressed) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        for (control in layout.controls) {
            when (val action = control.action) {
                is Action.Press -> drawButton(canvas, control, nameOf(action.button), action.button in state.buttons)
                is Action.Trigger -> {
                    val value = if (action.left) state.leftTrigger else state.rightTrigger
                    drawButton(canvas, control, if (action.left) "LT" else "RT", value > 0)
                }
                is Action.Stick ->
                    if (action.left) drawStick(canvas, control, state.leftX, state.leftY)
                    else drawStick(canvas, control, state.rightX, state.rightY)
                Action.DirectionPad -> drawDpad(canvas, control)
            }
        }
    }

    private fun drawButton(canvas: Canvas, c: Control, name: String, pressed: Boolean) {
        fill.color = if (pressed) pressedKey else key
        if (c.round) {
            canvas.drawCircle(c.cx, c.cy, c.halfWidth, fill)
            canvas.drawCircle(c.cx, c.cy, c.halfWidth, outline)
        } else {
            val l = c.cx - c.halfWidth
            val t = c.cy - c.halfHeight
            val r = c.cx + c.halfWidth
            val b = c.cy + c.halfHeight
            canvas.drawRoundRect(l, t, r, b, c.halfHeight, c.halfHeight, fill)
            canvas.drawRoundRect(l, t, r, b, c.halfHeight, c.halfHeight, outline)
        }
        text.color = if (pressed) pressedLabel else label
        text.textSize = c.halfHeight * 0.9f
        canvas.drawText(name, c.cx, c.cy - (text.ascent() + text.descent()) / 2, text)
    }

    private fun drawStick(canvas: Canvas, c: Control, x: Float, y: Float) {
        fill.color = panel
        canvas.drawCircle(c.cx, c.cy, c.halfWidth, fill)
        canvas.drawCircle(c.cx, c.cy, c.halfWidth, outline)
        val travel = c.halfWidth * 0.5f
        fill.color = key
        canvas.drawCircle(c.cx + x * travel, c.cy + y * travel, c.halfWidth * 0.5f, fill)
        canvas.drawCircle(c.cx + x * travel, c.cy + y * travel, c.halfWidth * 0.5f, outline)
    }

    private fun drawDpad(canvas: Canvas, c: Control) {
        fill.color = panel
        canvas.drawCircle(c.cx, c.cy, c.halfWidth, fill)
        canvas.drawCircle(c.cx, c.cy, c.halfWidth, outline)
        for ((x, y, directions) in DPAD_ARMS) {
            fill.color = if (state.dpad in directions) pressedKey else key
            val armX = c.cx + x * c.halfWidth * 0.58f
            val armY = c.cy + y * c.halfWidth * 0.58f
            val half = c.halfWidth * 0.24f
            canvas.drawRoundRect(armX - half, armY - half, armX + half, armY + half, half / 3, half / 3, fill)
        }
    }

    private fun nameOf(button: Button) = when (button) {
        Button.LS -> "L3"
        Button.RS -> "R3"
        Button.BACK -> "⧉"
        Button.START -> "☰"
        Button.GUIDE -> "★"
        else -> button.name
    }

    private companion object {
        val DPAD_ARMS = listOf(
            Triple(0f, -1f, setOf(Dpad.UP_LEFT, Dpad.UP, Dpad.UP_RIGHT)),
            Triple(1f, 0f, setOf(Dpad.UP_RIGHT, Dpad.RIGHT, Dpad.DOWN_RIGHT)),
            Triple(0f, 1f, setOf(Dpad.DOWN_RIGHT, Dpad.DOWN, Dpad.DOWN_LEFT)),
            Triple(-1f, 0f, setOf(Dpad.DOWN_LEFT, Dpad.LEFT, Dpad.UP_LEFT)),
        )
    }
}
