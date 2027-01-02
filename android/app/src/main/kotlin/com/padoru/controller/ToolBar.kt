package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * The few tools that are always there, in one row of icons. Their names show up when they're held.
 *
 * @param onDrag How far it's pulled by its grip, in pixels.
 */
@SuppressLint("ViewConstructor")
class ToolBar(context: Context, private val onDrag: (Float, Float) -> Unit) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density

    init {
        background = GradientDrawable().apply {
            cornerRadius = 12 * dp
            setColor(context.getColor(R.color.fill))
        }
        isClickable = true // Or touches between the tools would reach the layout below.
        isFocusable = false // Only what's in it, or a keyboard would mark all of it.
        val grip = ImageView(context).apply {
            setImageResource(R.drawable.ic_grip)
            imageTintList = ColorStateList.valueOf(context.getColor(R.color.soft))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = context.getString(R.string.move_tools)
            setOnTouchListener(Mover())
        }
        addView(grip, LayoutParams(px(32), px(HEIGHT_DP)))
    }

    fun add(icon: Int, name: Int, onTap: () -> Unit) = iconButton(context, icon, context.getString(name), onTap).also { addView(it, LayoutParams(px(WIDTH_DP), px(HEIGHT_DP))) }

    /** What it does next. */
    fun change(tool: ImageButton, icon: Int, name: Int) {
        tool.setImageResource(icon)
        tool.contentDescription = context.getString(name)
        tool.tooltipText = tool.contentDescription
    }

    /** @param isOn Whether it's what touches do now. */
    fun show(tool: ImageButton, isEnabled: Boolean = true, isOn: Boolean = false) {
        tool.isEnabled = isEnabled
        tool.imageTintList = ColorStateList.valueOf(context.getColor(if (isEnabled) R.color.text else R.color.light_off))
        if (tool.isSelected == isOn) return
        tool.isSelected = isOn
        tool.background = touchable(context, if (isOn) R.color.background else null)
    }

    private inner class Mover : OnTouchListener {
        private var x = 0f
        private var y = 0f

        @SuppressLint("ClickableViewAccessibility") // There's nothing to click, only to drag.
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_MOVE) onDrag(event.rawX - x, event.rawY - y)
            x = event.rawX
            y = event.rawY
            return true
        }
    }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        const val WIDTH_DP = 42
        const val HEIGHT_DP = 48
    }
}
