package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.padoru.core.Action
import com.padoru.core.Box
import com.padoru.core.Button
import com.padoru.core.Colours
import com.padoru.core.Control
import com.padoru.core.Corners
import com.padoru.core.Design
import com.padoru.core.Dpad
import com.padoru.core.Edge
import com.padoru.core.Flash
import com.padoru.core.GamepadState
import com.padoru.core.InputEngine
import com.padoru.core.Letters
import com.padoru.core.Look
import com.padoru.core.Macro
import com.padoru.core.PadLayout
import com.padoru.core.Picture
import com.padoru.core.Profile
import com.padoru.core.Shades
import com.padoru.core.Skin
import com.padoru.core.Steering
import com.padoru.core.Strength
import com.padoru.core.TouchMapper
import com.padoru.core.Touched
import com.padoru.core.hasBase
import com.padoru.core.with
import java.util.IdentityHashMap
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

    /** Whether it also draws what's behind the buttons. Otherwise, that has to be there already. */
    var hasGround = true

    /** In pixels. Lines get thinner with the controller, but not thinner than this. */
    var leastLine = 0f

    private var layout = PadLayout(emptyList())

    /** In the order of the layout's controls. */
    private var skins = emptyList<Skin>()

    /** What's behind each, and the greys for that. */
    private var shades = emptyList<Shades>()

    /** What those with a picture are filled with, and the same for what's around a stick. */
    private val filling = IdentityHashMap<Control, Filling>()
    private val around = IdentityHashMap<Control, Filling>()

    /**
     * @property picture Kept while it's drawn, or it would be loaded again and again.
     * @property rest What's around it, if anything.
     * @property opacity In percent.
     */
    private class Filling(val picture: Pictures.Loaded, val paint: Paint, val all: RectF, val rest: Int?, val opacity: Int)

    private val pictures = (context.applicationContext as PadoruApp).pictures
    private val fonts = (context.applicationContext as PadoruApp).fonts
    private val bounds = Rect()
    private val onPicture = { color(); invalidate() }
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

    private val ground = Ground(context)
    private val icons = Icons(context)
    private val sign = Path()
    private val dome = Path()
    private val cross = Path()
    private val arrow = Path()
    private val filled = RectF()

    /** What letters and icons get around them on the button that's being drawn. */
    private var edge: Int? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = MEDIUM
        strokeJoin = Paint.Join.ROUND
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

    /** Whether nothing is touched or still going on. */
    val isIdle get() = touched == Touched() && engine.running == null

    /** For when the connection is gone: they'd go on with nobody watching, and press again once it's back. */
    fun stopMacros() {
        val now = SystemClock.uptimeMillis()
        give(engine.stopMacros(now), now)
        light()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pictures.listen(onPicture)
        onPicture() // One may have come meanwhile.
    }

    override fun onDetachedFromWindow() {
        pictures.forget(onPicture)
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
        color()
        mapper = TouchMapper(layout)
        engine.use(profile, macros)
        extras = layout.controls.mapNotNull { (it.action as? Action.Extra)?.number }.associateWith { Lamp() }
        crosses = layout.controls.filter { it.usedAs == Steering.CROSS }.associate { it.action to ARMS.map { Lamp() } }
        lamps = buttons.values + leftTrigger + rightTrigger + arrows.values + turbo + extras.values + crosses.values.flatten()
        outline.strokeWidth = maxOf(Profile.unit(usableWidth, height.toFloat()) / 2, leastLine)
        releaseAll()
    }

    /** Works out all colours. Nothing is let go of, as a picture can take a moment to come. */
    private fun color() {
        val all = layout.controls.map { ground.skinOf(profile.look, it, width.toFloat(), height.toFloat()) }
        skins = all.map { it.first }
        shades = all.map { it.second }
        filling.clear()
        around.clear()
        for (c in layout.controls) {
            val look = c.look
            if (look.fill == Look.PICTURE) fill(look.picture, c.inside(), look.fillOpacity)?.let { filling[c] = it }
            if (look.base == Look.PICTURE && c.action.hasBase) fill(look.basePicture, c.box(), look.baseOpacity)?.let { around[c] = it }
        }
    }

    /** Null if there's no picture, or not yet. */
    private fun fill(placed: Picture?, frame: Box, opacity: Int): Filling? {
        val picture = pictures.find(placed?.id) ?: return null
        val box = placed!!.on(frame, picture.width, picture.height)
        val where = Matrix().apply {
            setScale(box.width / picture.width, box.height / picture.height)
            postTranslate(box.left, box.top)
        }
        return Filling(picture, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(picture.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(where) }
            if (placed.rest == null) alpha = opacity * 255 / 100
        }, RectF(box.left, box.top, box.right, box.bottom), placed.rest, opacity)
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
        if (hasGround) ground.draw(canvas, profile.look, width.toFloat(), height.toFloat())
        for ((i, control) in layout.controls.withIndex()) {
            val skin = skins[i]
            fun colours(lamp: Lamp) = if (lamp.isLit(now)) skin.down else skin.up
            when (val action = control.action) {
                is Action.Press -> drawButton(canvas, control, action.button, colours(buttons.getValue(action.button)))
                is Action.Trigger -> {
                    val isLit = (if (action.left) leftTrigger else rightTrigger).isLit(now)
                    drawTrigger(canvas, control, control.look.wordsOn(action).orEmpty(), skin, isLit, if (action.left) leftPull else rightPull)
                }
                is Action.Arrow -> colours(arrows.getValue(action.to)).let { colours ->
                    drawShape(canvas, control, colours)
                    val size = min(control.halfWidth, control.halfHeight) * 0.3f
                    if (isOwn(control)) drawName(canvas, control, control.look.text.orEmpty(), BAR_TEXT, colours.letter)
                    else if (control.look.hasLetters) drawArrow(canvas, control.cx + action.to.x * size / 2, control.cy + action.to.y * size / 2, action.to, size, colours.letter)
                    if (hasTurbo(control)) drawTurbo(canvas, control, colours.letter)
                }
                is Action.Extra -> colours(extras.getValue(action.number)).let { colours ->
                    drawShape(canvas, control, colours)
                    if (control.look.hasLetters) drawName(canvas, control, profile.extra(action.number).name, BAR_TEXT, colours.letter)
                }
                Action.Turbo -> colours(turbo).let { colours ->
                    drawShape(canvas, control, colours)
                    if (isOwn(control)) drawName(canvas, control, control.look.text.orEmpty(), BAR_TEXT, colours.letter)
                    else if (control.look.hasLetters) icons.draw(canvas, R.drawable.ic_turbo, control.cx, control.cy, min(control.halfWidth, control.halfHeight) * 1.2f, colours.letter, edge)
                }
                is Action.Stick, Action.DirectionPad -> {
                    val arms = crosses[action]
                    if (arms != null && control.usedAs == Steering.CROSS) drawCross(canvas, control, skin, arms, now) else tilt(action, lit).let { (x, y) -> drawStick(canvas, control, skin, x, y) }
                    if (hasTurbo(control)) drawCornerTurbo(canvas, control, shades[i])
                }
            }
        }
        for ((i, number) in numbers.withIndex()) if (number != null && i < layout.controls.size) drawNumber(canvas, layout.controls[i], number, shades[i]) // Above all of them, as they can overlap.
        if (lamps.any { !it.isSettled }) postInvalidateOnAnimation()
    }

    /** Which way a stick or the D-pad is pushed, whatever it looks like. */
    private fun tilt(action: Action, state: GamepadState) = when (action) {
        Action.Stick(left = true) -> state.leftX to state.leftY
        Action.Stick(left = false) -> state.rightX to state.rightY
        else -> state.dpad.x to state.dpad.y
    }

    /** Whether the user typed what's on it. */
    private fun isOwn(c: Control) = c.look.hasLetters && c.look.letters == Letters.OWN && !c.look.text.isNullOrBlank()

    private fun drawButton(canvas: Canvas, c: Control, button: Button, colours: Colours) {
        drawShape(canvas, c, colours)
        val color = colours.letter
        val words = c.look.wordsOn(c.action)
        if (c.look.hasLetters) if (words != null) drawName(canvas, c, words, if (c.round && button !in STICKS) ROUND_TEXT else BAR_TEXT, color) else when (button) {
            Button.BACK -> icons.draw(canvas, R.drawable.ic_view, c.cx, c.cy, min(c.halfWidth, c.halfHeight) * 1.15f * sizeOn(c), color, edge)
            Button.START -> icons.draw(canvas, R.drawable.ic_menu, c.cx, c.cy, min(c.halfWidth, c.halfHeight) * 1.15f * sizeOn(c), color, edge)
            Button.GUIDE -> icons.draw(canvas, R.drawable.ic_home, c.cx, c.cy, min(c.halfWidth, c.halfHeight) * 1.3f * sizeOn(c), color, edge)
            else -> drawSign(canvas, c, button, color)
        }
        if (hasTurbo(c)) drawTurbo(canvas, c, color)
    }

    /** What a PlayStation controller has in the same place. */
    private fun drawSign(canvas: Canvas, c: Control, button: Button, color: Int) {
        val size = min(c.halfHeight, c.halfWidth) * 0.36f * sizeOn(c)
        sign.rewind()
        when (button) {
            Button.A -> {
                sign.moveTo(c.cx - size, c.cy - size)
                sign.lineTo(c.cx + size, c.cy + size)
                sign.moveTo(c.cx + size, c.cy - size)
                sign.lineTo(c.cx - size, c.cy + size)
            }
            Button.B -> sign.addCircle(c.cx, c.cy, size * 1.1f, Path.Direction.CW)
            Button.X -> sign.addRect(c.cx - size, c.cy - size, c.cx + size, c.cy + size, Path.Direction.CW)
            else -> {
                // Its middle is lower than half of its height.
                sign.moveTo(c.cx, c.cy - size * 1.25f)
                sign.lineTo(c.cx + size * 1.15f, c.cy + size * 0.75f)
                sign.lineTo(c.cx - size * 1.15f, c.cy + size * 0.75f)
                sign.close()
            }
        }
        val line = outline.strokeWidth
        outline.strokeWidth = line * 1.7f // About as strong as a letter.
        drawLine(canvas, sign, color)
        outline.strokeWidth = line
    }

    /** A linear one has an arrow to the edge where it's 1, and fills up towards it. */
    private fun drawTrigger(canvas: Canvas, c: Control, name: String, skin: Skin, isLit: Boolean, pull: Float) {
        val isValue = isLit && isTrial && c.full != null // A tactile one is only ever pressed or not.
        val words = if (isValue) String.format(Locale.ROOT, "%.2f", pull) else name
        fun draw(colours: Colours) {
            drawShape(canvas, c, colours)
            c.full?.let { drawArrow(canvas, c, it, colours.mark) }
            if (isValue || c.look.hasLetters) drawName(canvas, c, words, if (isValue) VALUE_TEXT else BAR_TEXT, colours.letter)
            if (hasTurbo(c)) drawTurbo(canvas, c, colours.letter)
        }
        if (!isLit || c.full == null) return draw(if (isLit) skin.down else skin.up)
        draw(skin.up)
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
        draw(skin.down)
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
        drawLine(canvas, arrow, color)
    }

    private fun drawLine(canvas: Canvas, path: Path, color: Int) {
        val line = outline.strokeWidth
        edge?.let {
            outline.strokeWidth = line + 2 * edgeWidth
            outline.color = it
            canvas.drawPath(path, outline)
            outline.strokeWidth = line
        }
        outline.color = color
        canvas.drawPath(path, outline)
    }

    /** On each side of a line. */
    private val edgeWidth get() = maxOf(outline.strokeWidth * 0.6f, resources.displayMetrics.density * 0.6f)

    /** Not while the turbo button is off. */
    private fun hasTurbo(c: Control) = c.turbo != null && (c.alwaysTurbo || engine.isTurboOn || !profile.hasTurboButton)

    /** Beside the name, both would be tiny on anything that isn't wide. */
    private fun isTurboBelow(c: Control) = c.round || c.halfWidth < c.halfHeight * 1.5f

    /** How far the name can go to each side of the middle without touching the turbo mark or the arrow. */
    private fun roomFor(c: Control): Float {
        val small = min(c.halfWidth, c.halfHeight)
        var room = c.halfWidth * WIDEST_TEXT / 2
        if (c.full == Edge.LEFT || c.full == Edge.RIGHT) room = min(room, c.halfWidth - small * 0.48f)
        if (hasTurbo(c) && !isTurboBelow(c)) room = min(room, c.halfWidth * TURBO_BESIDE - small * 0.31f)
        return room
    }

    /** A small mark below the name, or beside it if there's no room below. */
    private fun drawTurbo(canvas: Canvas, c: Control, color: Int) {
        val size = min(c.halfWidth, c.halfHeight) * 0.5f
        val isBelow = isTurboBelow(c)
        // Never where the arrow of a linear trigger is.
        val side = if (c.full == (if (isBelow) Edge.BOTTOM else Edge.RIGHT)) -1 else 1
        icons.draw(canvas, R.drawable.ic_turbo, if (isBelow) c.cx else c.cx + side * c.halfWidth * TURBO_BESIDE, if (isBelow) c.cy + side * c.halfHeight * 0.66f else c.cy, size, color, edge)
    }

    /** On the edge at the upper right, as turbo is marked at the bottom. */
    private fun drawNumber(canvas: Canvas, c: Control, number: Int, shades: Shades) {
        val size = min(c.halfWidth, c.halfHeight)
        val x = c.cx + c.halfWidth - size * 0.25f
        val y = c.cy - c.halfHeight + size * 0.25f
        fill.color = shades.background
        outline.color = shades.ring
        for (paint in listOf(fill, outline)) canvas.drawCircle(x, y, size * 0.45f, paint)
        text.color = shades.text
        text.textSize = size * 0.7f
        canvas.drawText("$number", x, y - (text.ascent() + text.descent()) / 2, text)
    }

    /** The same next to a stick or D-pad, where the thumb and the knob aren't. */
    private fun drawCornerTurbo(canvas: Canvas, c: Control, shades: Shades) =
        icons.draw(canvas, R.drawable.ic_turbo, c.cx + c.halfWidth * 0.84f, c.cy + c.halfHeight * 0.84f, min(c.halfWidth, c.halfHeight) * 0.28f, shades.text, shades.textEdge)

    private fun drawShape(canvas: Canvas, c: Control, colours: Colours) = paint(canvas, c, colours) {
        val small = min(c.halfWidth, c.halfHeight)
        val round = if (c.corners == Corners.SMALL) small * 0.35f else small
        if (c.round) canvas.drawOval(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, it)
        else if (c.corners == Corners.TOP) canvas.drawPath(dome.apply {
            rewind()
            for (i in corners.indices) corners[i] = if (i < 4) small else small * 0.25f
            addRoundRect(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, corners, Path.Direction.CW)
        }, it)
        else canvas.drawRoundRect(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, round, round, it)
    }

    /** Across and down for each, from the upper left one. */
    private val corners = FloatArray(8)

    /** First what's inside, then the line around it, if there are any. */
    private inline fun paint(canvas: Canvas, c: Control, colours: Colours, filling: Map<Control, Filling> = this.filling, draw: (Paint) -> Unit) {
        edge = colours.letterEdge
        if (colours.hasPicture) filling[c]?.let {
            val rest = it.rest
            // Both together are as see-through as the picture alone would be.
            if (rest == null) canvas.save() else canvas.saveLayerAlpha(c.cx - c.halfWidth, c.cy - c.halfHeight, c.cx + c.halfWidth, c.cy + c.halfHeight, it.opacity * 255 / 100)
            if (rest != null) { fill.color = rest; draw(fill) }
            canvas.clipRect(it.all) // Or its edges would go on to the button's.
            draw(it.paint)
            canvas.restore()
        }
        colours.fill?.let { fill.color = it; draw(fill) }
        val color = colours.outline ?: return
        colours.edge?.let {
            val line = outline.strokeWidth
            outline.strokeWidth = line + 2 * edgeWidth
            outline.color = it
            draw(outline)
            outline.strokeWidth = line
        }
        outline.color = color
        draw(outline)
    }

    private fun drawName(canvas: Canvas, c: Control, name: String, size: Float, color: Int) {
        text.color = color
        text.textSize = min(c.halfHeight, c.halfWidth * NARROWEST) * size * sizeOn(c)
        text.typeface = fonts.of(c.look.font)
        val widest = 2 * roomFor(c)
        text.measureText(name).let { if (it > widest) text.textSize *= widest / it }
        // Fonts have their letters at any height, so that's measured.
        text.getTextBounds("X", 0, 1, bounds)
        val y = c.cy - bounds.exactCenterY()
        edge?.let {
            text.style = Paint.Style.STROKE
            text.strokeWidth = text.textSize * 0.14f
            text.color = it
            canvas.drawText(name, c.cx, y, text)
            text.style = Paint.Style.FILL
            text.color = color
        }
        canvas.drawText(name, c.cx, y, text)
        text.typeface = MEDIUM
    }

    private fun sizeOn(c: Control) = (c.look.letterSize ?: Look.FULL) / 100f

    private fun drawStick(canvas: Canvas, c: Control, skin: Skin, x: Float, y: Float) {
        paint(canvas, c, skin.base, around) { canvas.drawCircle(c.cx, c.cy, c.halfWidth, it) }
        val knob = c.halfWidth * KNOB
        val travel = c.halfWidth - knob
        // All of it moves, so that a picture goes with it.
        canvas.save()
        canvas.translate(x * travel, y * travel)
        paint(canvas, c, skin.knob) { canvas.drawCircle(c.cx, c.cy, knob, it) }
        canvas.restore()
    }

    private fun drawCross(canvas: Canvas, c: Control, skin: Skin, arms: List<Lamp>, now: Long) {
        if (c.look.design != Design.OUTLINE || c.look.base != null) paint(canvas, c, skin.base, around) { canvas.drawCircle(c.cx, c.cy, c.halfWidth, it) }
        val half = c.halfWidth * 0.33f
        val end = c.halfWidth * 0.86f
        cross.rewind()
        cross.moveTo(c.cx - half, c.cy - end)
        for ((x, y) in listOf(half to -end, half to -half, end to -half, end to half, half to half, half to end, -half to end, -half to half, -end to half, -end to -half, -half to -half))
            cross.lineTo(c.cx + x, c.cy + y)
        cross.close()
        paint(canvas, c, skin.up.copy(outline = null, edge = null)) { canvas.drawPath(cross, it) }
        fill.color = if (c.look.pressed == Look.NONE) Look.NONE else skin.down.fill ?: skin.up.letter
        for ((arm, lamp) in ARMS.zip(arms)) {
            if (!lamp.isLit(now)) continue
            val (x, y) = arm
            val middle = (half + end) / 2
            val length = (end - half) / 2
            val halfX = if (x == 0f) half else length
            val halfY = if (y == 0f) half else length
            canvas.drawRect(c.cx + x * middle - halfX, c.cy + y * middle - halfY, c.cx + x * middle + halfX, c.cy + y * middle + halfY, fill)
        }
        edge = skin.up.edge
        skin.up.outline?.let { drawLine(canvas, cross, it) }
    }

    private companion object {
        // How large the letters are, compared to half of the control's height, or of its width if it's narrow.
        const val NARROWEST = 1.3f
        const val WIDEST_TEXT = 1.5f
        const val ROUND_TEXT = 0.85f
        const val TURBO_BESIDE = 0.62f
        const val BAR_TEXT = 0.73f
        const val VALUE_TEXT = 0.6f
        val STICKS = setOf(Button.LS, Button.RS)

        /** Up, right, down and left. */
        val ARMS = listOf(0f to -1f, 1f to 0f, 0f to 1f, -1f to 0f)
    }
}
