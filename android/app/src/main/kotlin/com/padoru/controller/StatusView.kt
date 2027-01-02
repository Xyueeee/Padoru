package com.padoru.controller

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.padoru.core.Area
import com.padoru.core.Box
import com.padoru.core.Look
import com.padoru.core.Profile

/** How the connection is doing: the lights, and a message below them. The same while playing, in the editor and in its previews. */
class StatusView(context: Context) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    val lights = LightsView(context)
    val words = EdgedText(context).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        keepOnOneLine() // Always in the same place, as LB and RB are next to it on small phones.
        // Larger text would cover the buttons below on small phones.
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14 * resources.configuration.fontScale.coerceAtMost(1.3f))
        setTextColor(context.getColor(R.color.text))
        minHeight = (wordsDp * dp).toInt()
        visibility = View.INVISIBLE // Always with its room, which is also for tapping the lights.
    }

    private val ground = Ground(context)
    private val pictures = (context.applicationContext as PadoruApp).pictures

    /** What's behind it: the look, the size of the screen and which part of that. */
    private var behind: Triple<Look, Area, Box>? = null
    private val onPicture = ::color

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(lights, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(words, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    /** An empty [text] takes the words away. */
    fun say(text: String) {
        // This is called all the time, and setting it again would draw the whole screen again.
        if (words.text.toString() == text) return
        words.text = text
        words.visibility = if (text.isEmpty()) INVISIBLE else VISIBLE
    }

    /** Moves it to where it is in [profile], on a screen of this size. */
    fun place(profile: Profile, area: Area) {
        lights.style = profile.lightsStyle
        lights.hasNumber = profile.showsPlayer
        val place = profile.lights(area, LightsView.sizeOn((area.before + area.width + area.after).toInt(), area.height.toInt(), dp, profile.lightsStyle))
        translationX = area.before + place.cx - width / 2f
        translationY = place.cy - place.halfHeight
        standOn(profile.look, area, place.copy(cx = place.cx + area.before).box())
    }

    /** Has the colours that are seen on that [part] of a screen. */
    fun standOn(look: Look, area: Area, part: Box) {
        behind = Triple(look, area, part)
        color()
    }

    private fun color() {
        val (look, area, part) = behind ?: return
        val palette = ground.contextAt(look, area.before + area.width + area.after, area.height, part)
        val isOther = look.ground != null && look.ground != Look.BLACK && look.ground != Look.WHITE
        lights.palette = palette
        lights.isOnPicture = isOther
        words.setTextColor(palette.getColor(R.color.text))
        words.edge = if (isOther) palette.getColor(R.color.background) else null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pictures.listen(onPicture)
        onPicture()
    }

    override fun onDetachedFromWindow() {
        pictures.forget(onPicture)
        super.onDetachedFromWindow()
    }

    /** The words are as wide as the lights. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        lights.measure(widthMeasureSpec, heightMeasureSpec)
        words.layoutParams.width = lights.measuredWidth
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    companion object {
        /** One line in the largest text, or two if it can't move. */
        val wordsDp get() = if (ValueAnimator.areAnimatorsEnabled()) 26 else 48
    }
}

/** Text that's also seen where it's partly on dark and partly on light. */
class EdgedText(context: Context) : TextView(context) {
    var edge: Int? = null
        set(value) {
            if (field == value) return
            field = value
            if (value == null) setShadowLayer(0f, 0f, 0f, 0) else setShadowLayer(1.5f * resources.displayMetrics.density, 0f, 0f, value)
        }

    override fun onDraw(canvas: Canvas) = repeat(if (edge == null) 1 else 3) { super.onDraw(canvas) } // One shadow alone is too faint.
}
