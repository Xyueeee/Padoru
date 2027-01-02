package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.padoru.core.Action
import com.padoru.core.Button
import com.padoru.core.Control
import com.padoru.core.Dpad
import com.padoru.core.Edge
import com.padoru.core.Flash
import com.padoru.core.GamepadState
import com.padoru.core.InputEngine
import com.padoru.core.Macro
import com.padoru.core.PadLayout
import com.padoru.core.Profile
import com.padoru.core.Steering
import com.padoru.core.Strength
import com.padoru.core.TouchMapper
import com.padoru.core.Touched
import com.padoru.core.with
import java.util.Locale
import kotlin.math.min

/**
 * Draws the controller and reports every change in what the game gets.
 *
 * @param onChange Null if it's only looked at.
 */
@SuppressLint("ViewConstructor")
class PadView(context: Context, profile: Profile, private val onChange: ((state: GamepadState, touchedMs: Long) -> Unit)? = null) : View(context) {

    /** What's drawn and touched. Changing it lets go of everything. */
    var profile = profile
        set(value) {
            if (field == value) return
            field = value
            rebuildLayout()
        }

    /** What the layout can start, by id. */
    var macros = emptyMap<String, Macro>()
        set(value) {
            if (field == value) return
            field = value
            rebuildLayout()
        }

    /** Whether it can be tried out. Triggers then show their value. */
    var isTrial = false
        set(value) {
            if (field == value) return
            field = value
            releaseAll()
        }

    /** For each item, what's written next to it, to tell those with the same name apart. */
    var numbers = emptyList<Int?>()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Called for each press that should be felt. */
    var onFelt: ((Strength) -> Unit)? = null

    /** Called with the macro that the player started, and with null once it's over. */
    var onMacro: ((Macro?) -> Unit)? = null
    private var running: Macro? = null

    /** Called with the numbers of the extra keys that are held, when that changes. */
    var onExtras: ((Set<Int>) -> Unit)? = null

    /** What's lit without being pressed, to point it out. */
    var marked = Touched()
        set(value) {
            if (field == value) return
            field = value
            light()
        }

    private var layout = PadLayout(emptyList())
    private var mapper = TouchMapper(layout)
    private val engine = InputEngine()
    private var touched = Touched()
    private var state = GamepadState()

    /** Doesn't wait for drawing, or turbo would be uneven. */
    private val timer = Handler.createAsync(Looper.getMainLooper())
    private val tick = Runnable {
        val now = SystemClock.uptimeMillis()
        give(engine.tick(now), now)
        feel(engine.takeFelt())
        light()
    }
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
    private val arrows = Action.ARROWS.associate { it.to to Lamp() }
    private val turbo = Lamp()
    private var extras = emptyMap<Int, Lamp>()

    /** How far each was pulled last, as its lamp is still lit for a moment after a short tap. */
    private var leftPull = 0f
    private var rightPull = 0f

    /** One for each arm of everything that's drawn as a cross. */
    private var crosses = emptyMap<Action, List<Lamp>>()
    private var lamps = emptyList<Lamp>()

    private val background = context.getColor(R.color.background)
    private val label = context.getColor(R.color.text)
    private val ring = context.getColor(R.color.ring)
    private val icons = Icons(context)
    private val cross = Path()
    private val arrow = Path()
    private val filled = RectF()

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
        val before = touched
        touched = mapper.touched
        if (touched.extras != before.extras) onExtras?.invoke(touched.extras)
        give(engine.stop(), SystemClock.uptimeMillis())
        light()
    }

    /** For when the connection is gone: they'd go on with nobody watching, and press again once it's back. */
    fun stopMacros() {
        val now = SystemClock.uptimeMillis()
        give(engine.stopMacros(now), now)
        light()
    }

    override fun onDetachedFromWindow() {
        releaseAll()
        super.onDetachedFromWindow()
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
        if (Build.VERSION.SDK_INT >= 29 && onChange != null) systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
    }

    private fun rebuildLayout() {
        if (width == 0 || height == 0) return
        val usableWidth = (width - insetLeft - insetRight).toFloat()
        layout = profile.layout(insetLeft.toFloat(), 0f, usableWidth, height.toFloat(), insetLeft.toFloat(), insetRight.toFloat())
        mapper = TouchMapper(layout)
        engine.use(profile, macros)
        extras = layout.controls.mapNotNull { (it.action as? Action.Extra)?.number }.associateWith { Lamp() }
        crosses = layout.controls.filter { it.usedAs == Steering.CROSS }.associate { it.action to ARMS.map { Lamp() } }
        lamps = buttons.values + leftTrigger + rightTrigger + arrows.values + turbo + extras.values + crosses.values.flatten()
        outline.strokeWidth = Profile.unit(usableWidth, height.toFloat()) / 2
        releaseAll()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (onChange == null && !isTrial) return false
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
        update(event.eventTime)
        return true
    }

    private fun update(touchedMs: Long) {
        val new = mapper.touched
        val felt = mapper.takeFelt()
        if (new == touched) return
        if (new.extras != touched.extras) onExtras?.invoke(new.extras)
        touched = new
        give(engine.touch(new, SystemClock.uptimeMillis()), touchedMs)
        light()
        feel(maxOf(felt, engine.takeFelt()))
    }

    /** Call this after sending, which matters more. */
    private fun feel(felt: Strength) {
        if (felt != Strength.OFF) onFelt?.invoke(felt)
    }

    private fun give(new: GamepadState, touchedMs: Long) {
        timer.removeCallbacks(tick)
        if (new != state) {
            state = new
            onChange?.invoke(new, touchedMs)
        }
        engine.nextMs()?.let { timer.postAtTime(tick, it) }
    }

    private val lit get() = engine.lit.with(marked.state)

    private fun light() {
        if (engine.running != running) {
            running = engine.running
            onMacro?.invoke(running)
        }
        val lit = lit
        for ((button, lamp) in buttons) lamp.set(button in lit.buttons)
        leftTrigger.set(lit.leftTrigger > 0)
        rightTrigger.set(lit.rightTrigger > 0)
        if (lit.leftTrigger > 0) leftPull = lit.leftTrigger
        if (lit.rightTrigger > 0) rightPull = lit.rightTrigger
        for ((to, lamp) in arrows) lamp.set(to in lit.dpad.arrows)
        for ((number, lamp) in extras) lamp.set(number in engine.litExtras || number in marked.extras)
        turbo.set(engine.isTurboOn)
        for ((action, lamps) in crosses) {
            val (x, y) = tilt(action, lit)
            for ((arm, lamp) in ARMS.zip(lamps)) lamp.set(x * arm.first + y * arm.second > 0.5f) // Two of them at an angle.
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        for (control in layout.controls) {
            when (val action = control.action) {
                is Action.Press -> drawButton(canvas, control, action.button, buttons.getValue(action.button).isLit(now))
                is Action.Trigger -> {
                    val isLit = (if (action.left) leftTrigger else rightTrigger).isLit(now)
                    drawTrigger(canvas, control, if (action.left) "LT" else "RT", isLit, if (action.left) leftPull else rightPull)
                }
                is Action.Arrow -> arrows.getValue(action.to).isLit(now).let { isLit ->
                    drawShape(canvas, control, isLit)
                    val size = min(control.halfWidth, control.halfHeight) * 0.3f
                    drawArrow(canvas, control.cx + action.to.x * size / 2, control.cy + action.to.y * size / 2, action.to, size, if (isLit) background else label)
                    if (hasTurbo(control)) drawTurbo(canvas, control, if (isLit) background else label)
                }
                is Action.Extra -> extras.getValue(action.number).isLit(now).let { isLit ->
                    drawShape(canvas, control, isLit)
                    drawName(canvas, control, profile.extra(action.number).name, BAR_TEXT, isLit)
                }
                Action.Turbo -> turbo.isLit(now).let { isLit ->
                    drawShape(canvas, control, isLit)
                    icons.draw(canvas, R.drawable.ic_turbo, control.cx, control.cy, min(control.halfWidth, control.halfHeight) * 1.2f, if (isLit) background else label)
                }
                is Action.Stick, Action.DirectionPad -> {
                    val arms = crosses[action]
                    if (arms != null && control.usedAs == Steering.CROSS) drawCross(canvas, control, arms, now) else tilt(action, lit).let { (x, y) -> drawStick(canvas, control, x, y) }
                    if (hasTurbo(control)) drawCornerTurbo(canvas, control)
                }
            }
        }
        for ((control, number) in layout.controls.zip(numbers)) if (number != null) drawNumber(canvas, control, number) // Above all of them, as they can overlap.
        if (lamps.any { !it.isSettled }) postInvalidateOnAnimation()
    }

    /** Which way a stick or the D-pad is pushed, whatever it looks like. */
    private fun tilt(action: Action, state: GamepadState) = when (action) {
        Action.Stick(left = true) -> state.leftX to state.leftY
        Action.Stick(left = false) -> state.rightX to state.rightY
        else -> state.dpad.x to state.dpad.y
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
        if (hasTurbo(c)) drawTurbo(canvas, c, color)
    }

    /** A linear one has an arrow to the edge where it's 1, and fills up towards it. */
    private fun drawTrigger(canvas: Canvas, c: Control, name: String, isLit: Boolean, pull: Float) {
        val isValue = isLit && isTrial
        val words = if (isValue) String.format(Locale.ROOT, "%.2f", pull) else name
        fun draw(isLit: Boolean) {
            drawShape(canvas, c, isLit)
            c.full?.let { drawArrow(canvas, c, it, if (isLit) background else ring) }
            drawName(canvas, c, words, if (isValue) VALUE_TEXT else BAR_TEXT, isLit)
            if (hasTurbo(c)) drawTurbo(canvas, c, if (isLit) background else label)
        }
        if (!isLit || c.full == null) return draw(isLit)
        draw(false)
        val line = outline.strokeWidth
        filled.set(c.cx - c.halfWidth - line, c.cy - c.halfHeight - line, c.cx + c.halfWidth + line, c.cy + c.halfHeight + line)
        when (c.full!!) {
            Edge.TOP -> filled.top = filled.bottom - filled.height() * pull
            Edge.BOTTOM -> filled.bottom = filled.top + filled.height() * pull
            Edge.LEFT -> filled.left = filled.right - filled.width() * pull
            Edge.RIGHT -> filled.right = filled.left + filled.width() * pull
        }
        canvas.save()
        canvas.clipRect(filled)
        draw(true)
        canvas.restore()
    }

    private fun drawArrow(canvas: Canvas, c: Control, to: Edge, color: Int) {
        val way = when (to) {
            Edge.TOP -> Dpad.UP
            Edge.BOTTOM -> Dpad.DOWN
            Edge.LEFT -> Dpad.LEFT
            Edge.RIGHT -> Dpad.RIGHT
        }
        val size = min(c.halfWidth, c.halfHeight) * 0.13f
        drawArrow(canvas, c.cx + way.x * (c.halfWidth - size * 1.6f), c.cy + way.y * (c.halfHeight - size * 1.6f), way, size, color)
    }

    private fun drawArrow(canvas: Canvas, tipX: Float, tipY: Float, to: Dpad, size: Float, color: Int) {
        val x = to.x
        val y = to.y
        arrow.rewind()
        arrow.moveTo(tipX - (x - y) * size, tipY - (y - x) * size)
        arrow.lineTo(tipX, tipY)
        arrow.lineTo(tipX - (x + y) * size, tipY - (y + x) * size)
        outline.color = color
        canvas.drawPath(arrow, outline)
    }

    /** Not while the turbo button is off. */
    private fun hasTurbo(c: Control) = c.turbo != null && (c.alwaysTurbo || engine.isTurboOn || !profile.hasTurboButton)

    /** A small mark below the name, or beside it if there's no room below. */
    private fun drawTurbo(canvas: Canvas, c: Control, color: Int) {
        val size = min(c.halfWidth, c.halfHeight) * 0.5f
        val isBelow = c.round || c.halfHeight > c.halfWidth
        icons.draw(canvas, R.drawable.ic_turbo, if (isBelow) c.cx else c.cx + c.halfWidth * 0.62f, if (isBelow) c.cy + c.halfHeight * 0.66f else c.cy, size, color)
    }

    /** On the edge at the upper right, as turbo is marked at the bottom. */
    private fun drawNumber(canvas: Canvas, c: Control, number: Int) {
        val size = min(c.halfWidth, c.halfHeight)
        val x = c.cx + c.halfWidth - size * 0.25f
        val y = c.cy - c.halfHeight + size * 0.25f
        fill.color = background
        outline.color = ring
        for (paint in listOf(fill, outline)) canvas.drawCircle(x, y, size * 0.45f, paint)
        text.color = label
        text.textSize = size * 0.7f
        canvas.drawText("$number", x, y - (text.ascent() + text.descent()) / 2, text)
    }

    /** The same next to a stick or D-pad, where the thumb and the knob aren't. */
    private fun drawCornerTurbo(canvas: Canvas, c: Control) =
        icons.draw(canvas, R.drawable.ic_turbo, c.cx + c.halfWidth * 0.84f, c.cy + c.halfHeight * 0.84f, min(c.halfWidth, c.halfHeight) * 0.28f, label)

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
        text.textSize = min(c.halfHeight, c.halfWidth * NARROWEST) * size
        val widest = c.halfWidth * WIDEST_TEXT
        text.measureText(name).let { if (it > widest) text.textSize *= widest / it }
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

    private fun drawCross(canvas: Canvas, c: Control, arms: List<Lamp>, now: Long) {
        val half = c.halfWidth * 0.33f
        val end = c.halfWidth * 0.86f
        fill.color = label
        for ((arm, lamp) in ARMS.zip(arms)) {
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
        // How large the letters are, compared to half of the control's height, or of its width if it's narrow.
        const val NARROWEST = 1.3f
        const val WIDEST_TEXT = 1.5f
        const val ROUND_TEXT = 0.85f
        const val BAR_TEXT = 0.73f
        const val VALUE_TEXT = 0.6f

        /** Up, right, down and left. */
        val ARMS = listOf(0f to -1f, 1f to 0f, 0f to 1f, -1f to 0f)
    }
}
