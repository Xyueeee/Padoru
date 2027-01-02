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
import com.padoru.core.LightsStyle
import com.padoru.core.Look
import com.padoru.core.Mode
import com.padoru.core.Profile
import com.padoru.core.Signal
import com.padoru.core.signal
import kotlin.math.roundToInt

/** Shows how each kind of connection is doing, and which player this is. On its own, so that blinking doesn't draw the controller again. */
class LightsView(context: Context) : View(context) {
    var style = LightsStyle.ICONS
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }

    /** Whether the player number shows too. Screen readers always say it. */
    var hasNumber = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val number get() = if (hasNumber) player else 0

    /** Where its colours are from, as it can be on something that's light while the app is dark. */
    var palette: Context = context
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }

    /** On something that isn't one of the app's own backgrounds. Everything then has an edge, as it could be anything there. */
    var isOnPicture = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** In pixels for each layout unit, if it's only a sample. Otherwise, it fits the screen. */
    var fixedUnit: Float? = null

    private var lights = Lights(Light.OFF, Light.OFF, Light.OFF)
    private var player = 0
    private var unit = 0f

    /** How far down the middle of the icons is. */
    val iconY get() = style.height / 2 * unit

    private val icons = Icons(context)
    private val background get() = palette.getColor(R.color.background)
    private val soft get() = if (isOnPicture) onPicture else palette.getColor(R.color.soft)

    /** The usual greys could be the same as the picture. */
    private val onPicture get() = Look.mixed(palette.getColor(R.color.text), background, 75)
    private val edge get() = if (isOnPicture) background else null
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
        unit = fixedUnit ?: unitOn(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec), dp)
        setMeasuredDimension((style.width * unit).roundToInt(), (style.height * unit).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val signal = lights.signal
        val isOne = style == LightsStyle.DOT || style == LightsStyle.LABEL
        // Android's own switch for animations also turns this off. The colour still says it.
        val blinks = ValueAnimator.areAnimatorsEnabled() &&
            if (isOne) signal == Signal.CONNECTED_AND_MORE || signal == Signal.CONNECTING else Light.BUSY in listOf(lights.cable, lights.wifi, lights.bluetooth)
        val now = SystemClock.uptimeMillis()
        val isDim = blinks && now / BLINK_MS % 2 == 1L
        when (style) {
            LightsStyle.DOT, LightsStyle.LABEL -> drawSignal(canvas, signal, isDim)
            LightsStyle.DOTS -> drawDots(canvas, isDim)
            else -> drawIcons(canvas, isDim)
        }
        if (blinks) postInvalidateDelayed(BLINK_MS - now % BLINK_MS)
    }

    private val middle get() = style.width / 2 * unit

    private fun drawIcons(canvas: Canvas, isDim: Boolean) {
        val corner = when (lights.cableKind) {
            Mode.WINUSB -> R.drawable.ic_winusb
            Mode.MIDI -> R.drawable.ic_midi
            Mode.TETHERING -> R.drawable.ic_tethering
            else -> null
        }
        // In the middle, with or without the player number.
        val all = listOfNotNull<(Float) -> Unit>(
            { x: Float -> drawLight(canvas, x, lights.cable, R.drawable.ic_cable, R.drawable.ic_cable_used, isDim, corner) }.takeIf { isShown(lights.cable) },
            { x: Float -> drawLight(canvas, x, lights.wifi, R.drawable.ic_wifi, R.drawable.ic_wifi_used, isDim) }.takeIf { isShown(lights.wifi) },
            { x: Float -> drawLight(canvas, x, lights.bluetooth, R.drawable.ic_bluetooth, R.drawable.ic_bluetooth_used, isDim) }.takeIf { isShown(lights.bluetooth) },
            { x: Float -> drawPlayer(canvas, x, 5.5f) }.takeIf { number > 0 },
        )
        // Something always shows where the menu opens.
        if (all.isEmpty()) return drawDot(canvas, middle, colorOf(Light.OFF), isRing = false)
        for ((i, draw) in all.withIndex()) draw(middle + (i - (all.size - 1) / 2f) * GAP * unit)
    }

    private fun isShown(light: Light) = style != LightsStyle.USED || light != Light.OFF && light != Light.READY

    private fun drawPlayer(canvas: Canvas, x: Float, size: Float) = drawText(canvas, context.getString(R.string.player_short, number), x, iconY, size * unit, soft)

    /** In the order of the icons. */
    private fun drawDots(canvas: Canvas, isDim: Boolean) {
        val all = listOf(lights.cable, lights.wifi, lights.bluetooth)
        val first = middle - (if (number > 0) 1.5f * DOT_GAP + 1 else DOT_GAP) * unit
        for ((i, light) in all.withIndex()) drawDot(canvas, first + i * DOT_GAP * unit, dimmed(colorOf(light), light == Light.BUSY && isDim), isRing = light == Light.ASK)
        if (number > 0) drawPlayer(canvas, first + (3 * DOT_GAP + 1.5f) * unit, 4.5f)
    }

    /** One dot for everything, with a word if there's room for it. */
    private fun drawSignal(canvas: Canvas, signal: Signal, isDim: Boolean) {
        val color = palette.getColor(
            when (signal) {
                Signal.CONNECTED, Signal.CONNECTED_AND_MORE -> R.color.light_use
                Signal.CONNECTING -> R.color.light_busy
                Signal.NONE -> R.color.light_ask
            },
        )
        text.textSize = TEXT * unit
        val words = if (style == LightsStyle.LABEL) wordsFor(signal) else null
        val short = if (number > 0) context.getString(R.string.player_short, number) else null
        val parts = listOfNotNull(words, short).map { it to text.measureText(it) }
        val gap = 2.5f * unit
        val dot = 2 * DOT * unit
        var x = middle - (dot + parts.sumOf { (it.second + gap).toDouble() }.toFloat()) / 2
        drawDot(canvas, x + dot / 2, dimmed(color, isDim), isRing = signal == Signal.NONE)
        x += dot
        for ((what, width) in parts) {
            x += gap
            drawText(canvas, what, x + width / 2, iconY, TEXT * unit, if (what === words) palette.getColor(R.color.text) else soft)
            x += width
        }
    }

    private fun wordsFor(signal: Signal) = when (signal) {
        Signal.CONNECTING -> context.getString(R.string.lights_connecting)
        Signal.NONE -> context.getString(R.string.lights_none)
        else -> if (lights.wifi == Light.USE) context.getString(R.string.mode_wifi) else if (lights.bluetooth == Light.USE) context.getString(R.string.bluetooth) else lights.cableKind?.let(::nameOf) ?: context.getString(R.string.cable)
    }

    /** A ring also says without its colour that something is missing. */
    private fun drawDot(canvas: Canvas, x: Float, color: Int, isRing: Boolean) {
        edge?.let { fill.color = it; canvas.drawCircle(x, iconY, (DOT + 0.5f) * unit, fill) }
        fill.color = color
        if (!isRing) return canvas.drawCircle(x, iconY, DOT * unit, fill)
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 0.8f * unit
        canvas.drawCircle(x, iconY, (DOT - 0.4f) * unit, fill)
        fill.style = Paint.Style.FILL
    }

    private fun dimmed(color: Int, isDim: Boolean) = if (isDim) color and 0xffffff or (0x40 shl 24) else color

    private fun colorOf(light: Light) = if (light == Light.OFF && isOnPicture) onPicture else palette.getColor(
        when (light) {
            Light.OFF -> R.color.light_off
            Light.READY -> R.color.text
            Light.USE -> R.color.light_use
            Light.BUSY -> R.color.light_busy
            Light.ASK -> R.color.light_ask
        },
    )

    private fun drawLight(canvas: Canvas, x: Float, light: Light, icon: Int, usedIcon: Int, isDim: Boolean, corner: Int? = null) {
        val y = iconY
        val size = SIZE * unit
        val color = dimmed(colorOf(light), light == Light.BUSY && isDim)
        icons.draw(canvas, if (light == Light.USE) usedIcon else icon, x, y, size, color, edge)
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
        edge?.let {
            text.style = Paint.Style.STROKE
            text.strokeWidth = size * 0.16f
            text.color = it
            canvas.drawText(what, x, y - bounds.exactCenterY(), text)
            text.style = Paint.Style.FILL
            text.color = color
        }
        canvas.drawText(what, x, y - bounds.exactCenterY(), text)
    }

    companion object {
        /** What they take up on a screen of this size, with the words below. Nothing else may be there. */
        fun sizeOn(width: Int, height: Int, dp: Float, style: LightsStyle): LightsSize {
            val unit = unitOn(width, height, dp)
            return LightsSize(style.width * unit / 2, (style.height * unit + StatusView.wordsDp * dp) / 2, style.top * unit)
        }

        private fun unitOn(width: Int, height: Int, dp: Float) = Profile.unit(width.toFloat(), height.toFloat()).coerceAtMost(MAX_UNIT_DP * dp)

        // In the controller's layout units.
        private const val SIZE = 6.5f
        private const val GAP = 11f
        private const val DOT = 1.7f // Half of it.
        private const val DOT_GAP = 6f
        private const val TEXT = 4.5f
        private const val MAX_UNIT_DP = 4.5f
        private const val BLINK_MS = 500L
    }
}
