package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

/**
 * A number to type in, or to change by [by] with the buttons beside it.
 *
 * @param decimals How many it has after the point.
 */
@SuppressLint("ViewConstructor")
class NumberView(context: Context, name: String, detail: String?, private val by: Float, private val decimals: Int, private val onChange: (Float) -> Unit) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private var value = 0f
    private val field: EditText = textField(context, R.string.number, EditorInfo.IME_ACTION_DONE).apply {
        hint = null
        contentDescription = name
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, 0)
        setSelectAllOnFocus(true)
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        setOnEditorActionListener { _, _, _ -> leave(); true }
        setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) take() }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(12), px(4), 0, px(4))
        val words = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(TextView(context).apply { text = name; textSize = 16f; typeface = MEDIUM; setTextColor(context.getColor(R.color.text)) })
            if (detail != null) addView(TextView(context).apply { text = detail; textSize = 13f; setTextColor(context.getColor(R.color.soft)) })
        }
        addView(words, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(iconButton(context, R.drawable.ic_remove, context.getString(R.string.number_less, name)) { step(-1) }, LayoutParams(px(48), px(48)))
        addView(field, LayoutParams(px(72), px(44)))
        addView(iconButton(context, R.drawable.ic_add, context.getString(R.string.number_more, name)) { step(1) }, LayoutParams(px(48), px(48)))
    }

    fun show(new: Float) {
        value = new
        if (!field.hasFocus()) write()
    }

    private fun write() {
        val text = String.format(Locale.ROOT, "%.${decimals}f", value).let { if (it.trim('-', '0', '.').isEmpty()) it.trimStart('-') else it }
        if (field.text.toString() != text) field.setText(text)
    }

    /** To the next round one. */
    private fun step(way: Int) {
        leave()
        val at = value / by
        onChange(by * if (way > 0) floor(at + 1.01f) else ceil(at - 1.01f))
    }

    private fun take() {
        val typed = field.text.toString().replace(',', '.').toFloatOrNull()
        if (typed != null && typed.isFinite()) onChange(typed)
        write()
    }

    private fun leave() {
        if (!field.hasFocus()) return
        hideKeyboard(field)
        field.clearFocus()
    }

    private fun px(value: Int) = (value * dp).toInt()
}
