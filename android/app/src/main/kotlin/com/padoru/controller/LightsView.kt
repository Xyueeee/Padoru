package com.padoru.controller

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import com.padoru.core.Light
import com.padoru.core.Lights
import com.padoru.core.LightsSize
import com.padoru.core.Mode
import com.padoru.core.Profile
import kotlin.math.roundToInt

/** Shows how each kind of connection is doing, and which player this is. On its own, so that blinking doesn't draw the controller again. */
class LightsView(context: Context) : View(context) {
    private var lights = Lights(Light.OFF, Light.OFF, Light.OFF)
    private var player = 0
    private var unit = 0f

    /** How far down the middle of the icons is. */
    val iconY get() = Y * unit

    private val icons = Icons(context)
    private val background = context.getColor(R.color.background)
    private val soft = context.getColor(R.color.soft)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = MEDIUM
    }

    private val bounds = Rect()

    init {
        describe()
    }

    /** @param player 0 if it isn't known. */
    fun show(lights: Lights, player: Int) {
        if (lights == this.lights && player == this.player) return
        this.lights = lights
        this.player = player
        describe()
        invalidate()
    }

    private fun describe() {
        val kind = lights.cableKind?.let(::nameOf)
        contentDescription = listOfNotNull(
            describe(if (kind == null) context.getString(R.string.cable) else context.getString(R.string.cable_with_mode, kind), lights.cable),
            describe(context.getString(R.string.mode_wifi), lights.wifi),
            describe(context.getString(R.string.bluetooth), lights.bluetooth),
            if (player > 0) context.getString(R.string.player, player) else null,
        ).joinToString(". ")
    }

    private fun describe(name: String, light: Light) = context.getString(
        R.string.light, name,
        context.getString(
            when (light) {
                Light.OFF -> R.string.light_off
                Light.READY -> R.string.light_ready
                Light.USE -> R.string.light_use
                Light.BUSY -> R.string.light_busy
                Light.ASK -> R.string.light_ask
            },
        ),
    )

    private fun nameOf(mode: Mode) = when (mode) {
        Mode.WINUSB -> context.getString(R.string.mode_winusb)
        Mode.MIDI -> context.getString(R.string.mode_midi)
        Mode.TETHERING -> context.getString(R.string.mode_tethering)
        else -> null
    }

    /** As large as the controller's own controls, but not on tablets, where those are for whole hands. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val dp = resources.displayMetrics.density
        unit = unitOn(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec), dp)
        setMeasuredDimension((WIDTH * unit).roundToInt(), (HEIGHT * unit).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        // Android's own switch for animations also turns this off. The colour still says it.
        val blinks = Light.BUSY in listOf(lights.cable, lights.wifi, lights.bluetooth) && ValueAnimator.areAnimatorsEnabled()
        val now = SystemClock.uptimeMillis()
        val isDim = blinks && now / BLINK_MS % 2 == 1L
        val corner = when (lights.cableKind) {
            Mode.WINUSB -> R.drawable.ic_winusb
            Mode.MIDI -> R.drawable.ic_midi
            Mode.TETHERING -> R.drawable.ic_tethering
            else -> null
        }
        // In the middle, with or without the player number.
        val x = (WIDTH - (if (player > 0) 3 else 2) * GAP) / 2 * unit
        drawLight(canvas, x, lights.cable, R.drawable.ic_cable, R.drawable.ic_cable_used, isDim, corner)
        drawLight(canvas, x + GAP * unit, lights.wifi, R.drawable.ic_wifi, R.drawable.ic_wifi_used, isDim)
        drawLight(canvas, x + 2 * GAP * unit, lights.bluetooth, R.drawable.ic_bluetooth, R.drawable.ic_bluetooth_used, isDim)
        if (player > 0) drawText(canvas, context.getString(R.string.player_short, player), x + 3 * GAP * unit, Y * unit, 5.5f * unit, soft)
        if (blinks) postInvalidateDelayed(BLINK_MS - now % BLINK_MS)
    }

    private fun drawLight(canvas: Canvas, x: Float, light: Light, icon: Int, usedIcon: Int, isDim: Boolean, corner: Int? = null) {
        val y = Y * unit
        val size = SIZE * unit
        val color = context.getColor(
            when (light) {
                Light.OFF -> R.color.light_off
                Light.READY -> R.color.text
                Light.USE -> R.color.light_use
                Light.BUSY -> R.color.light_busy
                Light.ASK -> R.color.light_ask
            },
        ).let { if (light == Light.BUSY && isDim) it and 0xffffff or (0x40 shl 24) else it }
        icons.draw(canvas, if (light == Light.USE) usedIcon else icon, x, y, size, color)
        if (corner != null) {
            fill.color = background
            canvas.drawCircle(x + size * 0.52f, y + size * 0.3f, size * 0.31f, fill)
            icons.draw(canvas, corner, x + size * 0.52f, y + size * 0.3f, size * 0.46f, color)
        }
        fill.color = color
        if (light == Light.USE) canvas.drawRoundRect(x - size * 0.3f, y + size * 0.62f, x + size * 0.3f, y + size * 0.62f + 0.7f * unit, 0.35f * unit, 0.35f * unit, fill)
        if (light == Light.ASK) {
            canvas.drawCircle(x + size * 0.5f, y - size * 0.45f, size * 0.24f, fill)
            drawText(canvas, "!", x + size * 0.5f, y - size * 0.45f, size * 0.38f, background)
        }
    }

    private fun drawText(canvas: Canvas, what: String, x: Float, y: Float, size: Float, color: Int) {
        text.textSize = size
        text.color = color
        text.getTextBounds(what, 0, what.length, bounds) // What's really drawn, or it would sit lower than the icons.
        canvas.drawText(what, x, y - bounds.exactCenterY(), text)
    }

    companion object {
        /** What they take up on a screen of this size, with the words below. Nothing else may be there. */
        fun sizeOn(width: Int, height: Int, dp: Float): LightsSize {
            val unit = unitOn(width, height, dp)
            return LightsSize(WIDTH * unit / 2, (HEIGHT * unit + StatusView.wordsDp * dp) / 2, TOP * unit)
        }

        private fun unitOn(width: Int, height: Int, dp: Float) = Profile.unit(width.toFloat(), height.toFloat()).coerceAtMost(MAX_UNIT_DP * dp)

        // In the controller's layout units.
        private const val WIDTH = 56f
        private const val HEIGHT = 10f // Only what the icons and their signs need, as no button can be there.
        private const val Y = HEIGHT / 2
        private const val TOP = 12f - Y // At first, they're as far down as LB and RB.
        private const val SIZE = 6.5f
        private const val GAP = 11f
        private const val MAX_UNIT_DP = 4.5f
        private const val BLINK_MS = 500L
    }
}
