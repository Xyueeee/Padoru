package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.text.InputFilter
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.padoru.core.ColorCode
import com.padoru.core.Look
import kotlin.math.roundToInt

/** The colours that are one tap away, in the order they're shown in. */
private val SWATCHES = listOf(
    Look.BLACK to R.string.color_black, Look.WHITE to R.string.color_white, 0xFF808080.toInt() to R.string.color_grey,
    0xFFE53935.toInt() to R.string.color_red, 0xFFFB8C00.toInt() to R.string.color_orange, 0xFFFDD835.toInt() to R.string.color_yellow,
    0xFF43A047.toInt() to R.string.color_green, 0xFF00ACC1.toInt() to R.string.color_turquoise, 0xFF1E88E5.toInt() to R.string.color_blue,
    0xFF283593.toInt() to R.string.color_dark_blue, 0xFF8E24AA.toInt() to R.string.color_purple, 0xFFEC407A.toInt() to R.string.color_pink,
)

/** Its name if it's one of the usual ones, or its number. */
fun Context.nameOfColor(color: Int): String = SWATCHES.find { it.first == color }?.let { getString(it.second) } ?: ColorCode.write(color)

/** A colour as a circle. The line around it is there for those that are like the background. */
fun swatch(context: Context, color: Int) = GradientDrawable().apply {
    val dp = context.resources.displayMetrics.density
    shape = GradientDrawable.OVAL
    setColor(color)
    setStroke(dp.toInt().coerceAtLeast(1), context.getColor(R.color.ring))
    setSize((24 * dp).toInt(), (24 * dp).toInt())
}

/** A slider whose track shows what it leads to. */
@SuppressLint("ViewConstructor")
class Slider(context: Context, name: Int, most: Int, private val onMove: (value: Int, isDone: Boolean) -> Unit) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density

    /** Whether a finger is on it. A keyboard changes it in single steps instead. */
    private var isSliding = false
    private val bar = SeekBar(context).apply {
        max = most
        contentDescription = context.getString(name)
        splitTrack = false
        thumb = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(context.getColor(R.color.text))
            setStroke(px(2), context.getColor(R.color.background)) // To be seen on any colour.
            setSize(px(20), px(20))
        }
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, isUser: Boolean) {
                if (isUser) onMove(value, !isSliding)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                isSliding = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                isSliding = false
                onMove(bar.progress, true)
            }
        })
    }
    private val value = TextView(context).apply {
        textSize = 14f
        gravity = Gravity.END
        setTextColor(context.getColor(R.color.soft))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        addView(TextView(context).apply {
            text = context.getString(name)
            textSize = 14f
            setTextColor(context.getColor(R.color.soft))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(px(80), LayoutParams.WRAP_CONTENT))
        addView(bar, LayoutParams(0, px(48), 1f))
        addView(value, LayoutParams(px(44), LayoutParams.WRAP_CONTENT))
    }

    fun show(at: Int, colors: IntArray, words: String) {
        if (bar.progress != at) bar.progress = at
        if (value.text.toString() != words) value.text = words
        val track = bar.progressDrawable as? GradientDrawable ?: GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
            cornerRadius = 4 * dp
            setStroke(dp.toInt().coerceAtLeast(1), context.getColor(R.color.line))
            bar.progressDrawable = this
        }
        track.colors = colors
    }

    /** It keeps its place, or what's below would jump. */
    fun enable(isOn: Boolean) {
        bar.isEnabled = isOn
        alpha = if (isOn) 1f else 0.35f
    }

    private fun px(value: Int) = (value * dp).toInt()
}

/** How much of what's behind shows through. */
@SuppressLint("ViewConstructor")
class OpacityView(context: Context, onPick: (opacity: Int, isDone: Boolean) -> Unit) : FrameLayout(context) {
    private val slider = Slider(context, R.string.opacity, Look.OPACITIES.last - Look.OPACITIES.first) { at, isDone -> onPick(at + Look.OPACITIES.first, isDone) }

    init {
        setPadding((8 * resources.displayMetrics.density).toInt(), 0, (8 * resources.displayMetrics.density).toInt(), 0)
        addView(slider)
    }

    /** @param color Null if it isn't known, or if the buttons differ. */
    fun show(opacity: Int, color: Int?, isOn: Boolean = true) {
        val full = color?.takeIf(Look::isColor) ?: context.getColor(R.color.text)
        slider.show(opacity - Look.OPACITIES.first, intArrayOf(full and 0xFFFFFF, full), context.getString(R.string.percent, opacity))
        slider.enable(isOn)
    }
}

/**
 * The usual colours to tap, a field for the code of any other, and sliders to find one.
 *
 * @param hasOpacity Whether it can be see-through.
 * @param onPick With null for an opacity that stays. Also called while a slider is moved, and then once more when it's let go.
 */
@SuppressLint("ViewConstructor")
class ColorView(context: Context, private val hasOpacity: Boolean, private val onPick: (color: Int, opacity: Int?, isDone: Boolean) -> Unit) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private val buttons = SWATCHES.map { (color, name) ->
        ImageButton(context).apply {
            setImageDrawable(swatch(context, color))
            background = touchable(context, null)
            contentDescription = context.getString(name)
            tooltipText = contentDescription
            setOnClickListener { leaveField(); onPick(color, null, true) }
        }
    }

    /** Hue, strength and brightness. Kept here, as a grey has no hue that the slider could stay at. */
    private val hsv = floatArrayOf(210f, 0f, 0.5f)
    private var color: Int? = null
    private val hue = slider(R.string.color_hue, 0, 359)
    private val strength = slider(R.string.color_strength, 1, 100)
    private val brightness = slider(R.string.color_brightness, 2, 100)
    private val opacity = if (hasOpacity) OpacityView(context) { value, isDone -> onPick(color ?: Color.HSVToColor(hsv), value, isDone) } else null

    /** What was typed since the field was opened. Null if that's nothing. */
    private var typed: String? = null
    private var isShowing = false
    private val code: EditText = nameField(context, R.string.color_code, ::type, ::leaveField).apply {
        filters = arrayOf(InputFilter.LengthFilter(40))
        setSelectAllOnFocus(true)
        setOnFocusChangeListener { _, isIn -> if (!isIn) finish() }
    }
    private val help = TextView(context).apply {
        text = context.getString(R.string.color_code_help)
        textSize = 13f
        setTextColor(context.getColor(R.color.soft))
        setPadding(0, px(6), 0, px(6))
    }

    init {
        orientation = VERTICAL
        setPadding(px(8), 0, px(8), px(8))
        for (line in buttons.chunked(6)) addView(LinearLayout(context).apply {
            for (button in line) addView(button, LayoutParams(0, px(48), 1f))
        })
        addView(code, LayoutParams(LayoutParams.MATCH_PARENT, px(48)).apply { topMargin = px(4) })
        addView(help)
        for (slider in listOf(hue, strength, brightness)) addView(slider)
        opacity?.let { it.setPadding(0, 0, 0, 0); addView(it) }
        draw()
    }

    /** @param new Null if there isn't one, or if the buttons differ. The same for [seen], which is how much of it is seen. */
    fun show(new: Int?, seen: Int?) {
        for ((button, swatch) in buttons.zip(SWATCHES)) (swatch.first == new).let { isChosen ->
            if (button.isSelected == isChosen) return@let
            button.isSelected = isChosen
            button.setImageDrawable(if (isChosen) ticked(swatch.first) else swatch(context, swatch.first))
        }
        opacity?.show(seen ?: Look.OPACITIES.last, new)
        // Not while it's being typed.
        if (!code.hasFocus()) write(new?.let(ColorCode::write).orEmpty())
        if (new == color) return
        color = new
        if (new != null) {
            val before = hsv[0]
            Color.colorToHSV(new, hsv)
            if (hsv[1] == 0f) hsv[0] = before
        }
        draw()
    }

    private fun write(words: String) {
        if (code.text.toString() == words) return
        isShowing = true
        code.setText(words)
        isShowing = false
    }

    /** It shows as soon as it's complete. */
    private fun type(text: String) {
        if (isShowing) return
        typed = text
        val read = ColorCode.read(text)
        say(isWrong = false)
        if (read != null) pick(read, isDone = false)
    }

    private fun pick(read: ColorCode, isDone: Boolean) = onPick(read.color, read.opacity?.takeIf { hasOpacity }?.coerceIn(Look.OPACITIES), isDone)

    private fun say(isWrong: Boolean) {
        help.text = context.getString(if (isWrong) R.string.color_code_wrong else R.string.color_code_help)
        help.setTextColor(context.getColor(if (isWrong) R.color.text else R.color.soft))
    }

    /** The keyboard goes, and what was typed counts. */
    fun leaveField() {
        if (!code.hasFocus()) return
        hideKeyboard(code)
        code.clearFocus()
        if (code.hasFocus()) finish() // Android can give it back at once if nothing else takes it.
    }

    private fun finish() {
        val text = typed ?: return
        typed = null
        val read = ColorCode.read(text)
        say(isWrong = read == null && text.isNotBlank())
        if (read != null) {
            pick(read, isDone = true)
            write(ColorCode.write(read.color))
        } else color?.let { onPick(it, null, true) } // What showed in between ends here.
    }

    private fun ticked(color: Int) = LayerDrawable(arrayOf(swatch(context, color), InsetDrawable(context.getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(Look.blackOrWhite(color)) }, px(4))))

    private fun slider(name: Int, at: Int, most: Int) = Slider(context, name, most) { value, isDone ->
        leaveField()
        hsv[at] = if (at == 0) value.toFloat() else value / 100f
        // A grey would stay grey whatever the hue is.
        if (at == 0 && hsv[1] == 0f) hsv[1] = 1f
        val new = Color.HSVToColor(hsv)
        color = new // Or show() would work the sliders out again, a little different each time.
        draw()
        onPick(new, null, isDone)
    }

    private fun draw() {
        fun at(hue: Float = hsv[0], strength: Float = hsv[1], brightness: Float = hsv[2]) = Color.HSVToColor(floatArrayOf(hue, strength, brightness))
        fun percent(part: Float) = context.getString(R.string.percent, (part * 100).roundToInt())
        hue.show(hsv[0].roundToInt(), IntArray(7) { at(hue = it * 60f % 360, strength = 1f, brightness = 1f) }, context.getString(R.string.degrees, hsv[0].roundToInt()))
        strength.show((hsv[1] * 100).roundToInt(), intArrayOf(at(strength = 0f), at(strength = 1f)), percent(hsv[1]))
        brightness.show((hsv[2] * 100).roundToInt(), intArrayOf(Color.BLACK, at(brightness = 1f)), percent(hsv[2]))
    }

    private fun px(value: Int) = (value * dp).toInt()
}
