package com.padoru.controller

import android.animation.ValueAnimator
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.padoru.core.Area
import com.padoru.core.Profile

/** How the connection is doing: the lights, and a message below them. The same while playing, in the editor and in its previews. */
class StatusView(context: Context) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    val lights = LightsView(context)
    val words = TextView(context).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        keepOnOneLine() // Always in the same place, as LB and RB are next to it on small phones.
        // Larger text would cover the buttons below on small phones.
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14 * resources.configuration.fontScale.coerceAtMost(1.3f))
        setTextColor(context.getColor(R.color.text))
        minHeight = (wordsDp * dp).toInt()
        visibility = View.INVISIBLE // Always with its room, which is also for tapping the lights.
    }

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
        val place = profile.lights(area, LightsView.sizeOn((area.before + area.width + area.after).toInt(), area.height.toInt(), dp))
        translationX = area.before + place.cx - width / 2f
        translationY = place.cy - place.halfHeight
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
