package com.padoru.controller

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import kotlin.math.min

/**
 * The drawings of the guide. They show the same things, in the same shapes and at the same pace, as Guide.xaml of the PC app:
 * numbered parts appear one after another, a ring pulses where to tap, and the plug moves in.
 */
class GuidePicture(context: Context) : View(context) {
    /** @property width How much of the 520 it needs, in the middle. The rest is left out, so that it's larger. */
    enum class Scene(val width: Float = 520f) { OPEN, CODE, PLUG, SET_UP(280f), MIDI(160f), TETHERING(160f), BLUETOOTH(160f), ADD }

    private val icons = Icons(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val back = context.getColor(R.color.background)
    private val fill = context.getColor(R.color.fill)
    private val line = context.getColor(R.color.line)
    private val ring = context.getColor(R.color.ring)
    private val soft = context.getColor(R.color.soft)
    private val text = context.getColor(R.color.text)
    private var scene: Scene? = null
    private var code = ""
    private var startedMs = 0L

    /** Seconds since the start of the loop. With Android's animations off, everything is just there. */
    private var time = 0f
    private var isMoving = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO // The words next to it say the same.
    }

    fun show(new: Scene, code: String) {
        if (new == scene && code == this.code) return
        if (new != scene) startedMs = SystemClock.uptimeMillis()
        scene = new
        this.code = code
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val shown = scene ?: return
        isMoving = ValueAnimator.areAnimatorsEnabled()
        time = if (isMoving) (SystemClock.uptimeMillis() - startedMs) % LOOP_MS / 1000f else LOOP_MS / 1000f
        val scale = min(width / shown.width, height / HEIGHT)
        canvas.save()
        canvas.translate((width - WIDTH * scale) / 2, (height - HEIGHT * scale) / 2)
        canvas.scale(scale, scale)
        when (shown) {
            Scene.OPEN -> canvas.open()
            Scene.CODE -> canvas.code()
            Scene.PLUG -> canvas.plug()
            Scene.SET_UP -> canvas.setUp()
            Scene.MIDI -> canvas.midi()
            Scene.TETHERING -> canvas.tethering()
            Scene.BLUETOOTH -> canvas.at(196f, 6f) { upright { bluetooth(64f, 100f, 48f, text) } }
            Scene.ADD -> canvas.add()
        }
        canvas.restore()
        if (isMoving && shown != Scene.CODE && shown != Scene.BLUETOOTH) postInvalidateOnAnimation()
    }

    private fun Canvas.open() {
        at(30f, 58f) { controller() }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        for (i in 1..3) {
            paint.color = shaded(text, i)
            val radius = 10f + 10 * i
            val x = 222f + 14 * i - radius * 0.7f
            drawArc(x - radius, 110 - radius, x + radius, 110 + radius, -45f, 90f, false, paint)
        }
        at(300f, 36f) { pc { logo() } }
    }

    private fun Canvas.code() {
        at(30f, 58f) { phone { write(code, 95f, 61f, 28f, Paint.Align.CENTER, isBold = true) } }
        icons.draw(this, R.drawable.ic_next, 260f, 110f, 30f, soft)
        at(300f, 36f) { pc { box(30f, 38f, 130f, 44f, 6f, fill) } }
    }

    private fun Canvas.plug() {
        at(20f, 36f) { pc { logo() } }
        // Waits, moves in, and stays there.
        val push = ((time - STEP) / STEP).coerceIn(0f, 1f).let { 1 - (1 - it) * (1 - it) * (1 - it) }
        at(-26 + 38 * push, 0f) {
            stroke(210f, 110f, 262f, 110f, 4f)
            box(262f, 96f, 30f, 28f, 4f, fill)
            box(292f, 102f, 14f, 16f, 2f, soft, null)
        }
        at(316f, 58f) {
            box(0f, 0f, 180f, 104f, 14f)
            lights(90f)
            box(0f, 42f, 5f, 20f, 2f, ring, null)
        }
    }

    private fun Canvas.setUp() {
        at(135f, 20f) {
            box(0f, 0f, 250f, 150f, 8f)
            stroke(95f, 180f, 155f, 180f, 2.5f)
            stroke(125f, 150f, 125f, 180f, 2.5f)
            write(context.getString(R.string.draw_add_phone), 16f, 27f, 14f, isBold = true)
            for ((i, name) in listOf(R.string.mode_wifi, R.string.bluetooth, R.string.draw_winusb).withIndex()) {
                val y = 42f + 34 * i
                if (i == 2) box(12f, y, 226f, 30f, 5f, shaded(fill, 1), shaded(ring, 1))
                write(context.getString(name), 24f, y + 20, 13f, color = if (i == 2) text else soft)
            }
            tap(214f, 125f, 2)
        }
    }

    private fun Canvas.midi() = at(196f, 6f) {
        upright {
            write(context.getString(R.string.draw_usb), 14f, 33f, 13f, isBold = true)
            for ((i, name) in listOf(R.string.draw_files, R.string.draw_tethering, R.string.mode_midi, R.string.draw_charging).withIndex()) {
                val y = 55f + 34 * i
                circle(22f, y, 6f)
                write(context.getString(name), 36f, y + 4.5f, 12f)
            }
            circle(22f, 123f, 4f, shaded(text, 2), null)
            tap(98f, 123f, 1)
        }
    }

    private fun Canvas.tethering() = at(196f, 6f) {
        upright {
            write(context.getString(R.string.draw_hotspot), 14f, 33f, 13f, isBold = true)
            write(context.getString(R.string.mode_wifi), 14f, 66f, 12f, color = soft)
            write(context.getString(R.string.draw_usb), 14f, 94f, 13f)
            write(context.getString(R.string.bluetooth), 14f, 128f, 12f, color = soft)
            box(88f, 82f, 28f, 16f, 8f, line, null)
            circle(96f, 90f, 6f, text, null)
            box(88f, 82f, 28f, 16f, 8f, shaded(text, 2), null)
            circle(108f, 90f, 6f, shaded(back, 2), null)
            tap(102f, 90f, 1)
        }
    }

    private fun Canvas.add() {
        at(40f, 20f) {
            box(0f, 0f, 250f, 150f, 8f)
            stroke(95f, 180f, 155f, 180f, 2.5f)
            stroke(125f, 150f, 125f, 180f, 2.5f)
            write(context.getString(R.string.draw_add_device), 16f, 27f, 14f, isBold = true)
            box(12f, 42f, 226f, 34f, 5f, shaded(fill, 1), shaded(ring, 1))
            bluetooth(30f, 59f, 18f, shaded(text, 1))
            write(context.getString(R.string.bluetooth), 48f, 64f, 13f, color = shaded(text, 1))
            box(12f, 84f, 226f, 34f, 5f, shaded(fill, 2), shaded(ring, 2))
            write(context.getString(R.string.draw_your_phone), 48f, 106f, 13f, color = shaded(text, 2))
            tap(206f, 101f, 2)
        }
        at(332f, 6f) {
            upright {
                bluetooth(64f, 96f, 42f, text)
                icons.draw(this, R.drawable.ic_check, 64f, 152f, 26f, shaded(text, 3))
            }
        }
    }

    /** This phone with the app open. */
    private fun Canvas.controller() = phone {
        lights(95f)
        circle(34f, 62f, 16f)
        circle(62f, 82f, 11f)
        for ((x, y) in listOf(158f to 48f, 148f to 58f, 168f to 58f, 158f to 68f)) circle(x, y, 5f)
        circle(136f, 82f, 13f)
    }

    private fun Canvas.phone(inside: Canvas.() -> Unit) {
        box(0f, 0f, 190f, 104f, 14f)
        inside()
    }

    /** The phone outside of the app, as most of Android is used like this. */
    private fun Canvas.upright(inside: Canvas.() -> Unit) {
        box(0f, 0f, 128f, 208f, 16f)
        box(48f, 8f, 32f, 5f, 2f, line, null)
        inside()
    }

    private fun Canvas.pc(inside: Canvas.() -> Unit) {
        box(0f, 0f, 190f, 122f, 8f)
        stroke(70f, 148f, 120f, 148f, 2.5f)
        stroke(95f, 122f, 95f, 148f, 2.5f)
        inside()
    }

    private fun Canvas.logo() = icons.draw(this, R.drawable.ic_logo, 95f, 61f, 104f, text)

    /** The three at the top of the controller, which open the menu. */
    private fun Canvas.lights(x: Float) {
        for (i in -1..1) circle(x + 13 * i, 15f, 3.5f, ring, null)
    }

    private fun Canvas.bluetooth(x: Float, y: Float, size: Float, color: Int) = icons.draw(this, R.drawable.ic_bluetooth, x, y, size, color)

    private fun Canvas.tap(x: Float, y: Float, after: Int) = circle(x, y, 14f, Color.TRANSPARENT, shaded(text, after), 3f)

    private fun Canvas.at(x: Float, y: Float, what: Canvas.() -> Unit) {
        save()
        translate(x, y)
        what()
        restore()
    }

    private fun Canvas.box(x: Float, y: Float, width: Float, height: Float, radius: Float, inside: Int = back, outside: Int? = ring) {
        paint.style = Paint.Style.FILL
        paint.color = inside
        drawRoundRect(x, y, x + width, y + height, radius, radius, paint)
        if (outside == null) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = outside
        drawRoundRect(x, y, x + width, y + height, radius, radius, paint)
    }

    private fun Canvas.circle(x: Float, y: Float, radius: Float, inside: Int = back, outside: Int? = ring, stroke: Float = 2f) {
        paint.style = Paint.Style.FILL
        paint.color = inside
        drawCircle(x, y, radius, paint)
        if (outside == null) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = outside
        drawCircle(x, y, radius, paint)
    }

    private fun Canvas.stroke(x1: Float, y1: Float, x2: Float, y2: Float, width: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.color = ring
        drawLine(x1, y1, x2, y2, paint)
    }

    private fun Canvas.write(what: String, x: Float, y: Float, size: Float, align: Paint.Align = Paint.Align.LEFT, isBold: Boolean = false, color: Int = text) {
        paint.style = Paint.Style.FILL
        paint.color = color
        paint.textSize = size
        paint.textAlign = align
        paint.typeface = if (isBold) MEDIUM else Typeface.DEFAULT
        drawText(what, x, if (align == Paint.Align.CENTER) y - (paint.ascent() + paint.descent()) / 2 else y, paint)
    }

    /** The colour of a part that comes as number [order]. */
    private fun shaded(color: Int, order: Int): Int {
        val shown = if (isMoving) ((time - order * STEP) / FADE).coerceIn(0f, 1f) else 1f
        return Color.argb((Color.alpha(color) * shown).toInt(), Color.red(color), Color.green(color), Color.blue(color))
    }

    private companion object {
        const val WIDTH = 520f
        const val HEIGHT = 220f
        const val STEP = 0.7f
        const val FADE = 0.2f
        const val LOOP_MS = 4000L
    }
}
