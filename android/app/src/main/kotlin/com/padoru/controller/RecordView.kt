package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.padoru.core.Area
import com.padoru.core.Editor
import com.padoru.core.MacroRecorder
import com.padoru.core.Presets
import com.padoru.core.Profile
import com.padoru.core.Touched
import com.padoru.core.Step

/**
 * The layout in full size, to play what the macro should do. Nothing of it reaches the PC.
 *
 * @param onDone With what was played. Null if it isn't wanted.
 */
@SuppressLint("ViewConstructor")
class RecordView(context: Context, private val onDone: (List<Step>?) -> Unit) : FrameLayout(context) {
    private var recorder = MacroRecorder()
    private var held = Touched()
        set(value) {
            field = value
            recorder.add(value.state, SystemClock.uptimeMillis(), value.extras)
        }
    private val pad = PadView(context, Presets.STANDARD) { state, _ -> held = held.copy(state = state) }
    private val dp = resources.displayMetrics.density
    private val time = TextView(context).apply {
        textSize = 15f
        typeface = MEDIUM
        setTextColor(context.getColor(R.color.text))
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(4), 0, px(8), 0)
        minWidth = px(72)
    }
    private val bar = ToolBar(context, ::move)
    private var before = 0
    private var after = 0

    /** Where its middle is. Null until it has its first place. */
    private var barAt: Pair<Float, Float>? = null
    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.uptimeMillis()
            if (recorder.isFull(now)) return done()
            val text = if (recorder.hasStarted) context.getString(R.string.record_time, seconds(recorder.lengthMs(now)), seconds(recorder.longestMs).removeSuffix(".00")) else context.getString(R.string.record_wait)
            if (time.text.toString() != text) time.text = text
            postDelayed(this, TICK_MS)
        }
    }

    init {
        setBackgroundColor(context.getColor(R.color.background))
        pad.onExtras = { held = held.copy(extras = it) }
        pad.onFelt = (context.applicationContext as PadoruApp).vibrate::press
        bar.addView(time, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(48)))
        bar.add(R.drawable.ic_check, R.string.record_keep, ::done)
        bar.add(R.drawable.ic_close, R.string.record_drop) { onDone(null) }
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        addView(pad)
        addView(bar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

    val isOpen get() = visibility == VISIBLE

    /** @param recorder Knows how much room there is. */
    fun open(profile: Profile, recorder: MacroRecorder) {
        pad.profile = profile.copy(starts = emptyList()) // Or other macros would be recorded too.
        this.recorder = recorder
        barAt = null
        visibility = VISIBLE
        removeCallbacks(tick)
        tick.run()
        requestLayout()
    }

    fun close() {
        removeCallbacks(tick)
        visibility = GONE
        pad.releaseAll()
    }

    /** For when the app loses the screen mid-press. */
    fun letGo() = pad.releaseAll()

    private fun done() = onDone(recorder.stop(SystemClock.uptimeMillis()))

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        before = insets.displayCutout?.safeInsetLeft ?: 0
        after = insets.displayCutout?.safeInsetRight ?: 0
        return super.onApplyWindowInsets(insets)
    }

    private fun move(dx: Float, dy: Float) {
        barAt = bar.translationX + bar.width / 2f + dx to bar.translationY + bar.height / 2f + dy
        place()
    }

    /** Where it covers as little as possible, until the user moves it. */
    private fun place() {
        if (width == 0 || bar.width == 0) return
        val halfWidth = bar.width / 2f
        val halfHeight = bar.height / 2f
        val area = Area((width - before - after).toFloat(), height.toFloat(), before.toFloat(), after.toFloat())
        val (x, y) = barAt ?: Editor(pad.profile, area, { LightsView.sizeOn(width, height, dp, it) }, 0f).roomFor(halfWidth, halfHeight).let { (x, y) -> x + before to y }.also { barAt = it }
        bar.translationX = x.coerceIn(halfWidth, (width - halfWidth).coerceAtLeast(halfWidth)) - halfWidth
        bar.translationY = y.coerceIn(halfHeight, (height - halfHeight).coerceAtLeast(halfHeight)) - halfHeight
    }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        const val TICK_MS = 50L
    }
}
