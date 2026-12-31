package com.padoru.controller

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.padoru.core.Lights
import com.padoru.core.Page

/** What's at the end of a row. */
enum class End { NONE, ARROW, CHOSEN, NOT_CHOSEN, ON, OFF }

/**
 * One line of a page. Rows with the same content are equal, whatever a tap does, so that only what changed is drawn again.
 *
 * @property key Tells which one it is, as others can come and go above it.
 * @property color Of the icon and the [detail], or of the whole text of a note.
 * @property isDim Whether it can't work right now. The [detail] says why, so that stays readable.
 * @property isNote Whether it's only text, without a line below.
 * @property isText Whether that's what the page is about, so that it's easy to read.
 * @property status How it's going, below the [detail]. Null if there's nothing to say.
 * @property statusColor Of the [status], so that it doesn't look like a part of the [detail].
 */
data class Row(
    val key: Any,
    val title: String,
    val detail: String? = null,
    val icon: Int? = null,
    val color: Int = R.color.soft,
    val iconColor: Int = color,
    val end: End = End.NONE,
    val isNote: Boolean = false,
    val isDim: Boolean = false,
    val isText: Boolean = false,
    val status: String? = null,
    val statusColor: Int = R.color.text,
) {
    var onTap: (() -> Unit)? = null

    fun onTap(what: () -> Unit) = apply { onTap = what }
}

/** The menu over the controller: the list of pages on the left, the open one on the right, and the lights at the top. */
class MenuView(context: Context, private val onOpen: (Page) -> Unit, onBack: () -> Unit, onClose: () -> Unit, private val onSearch: (String) -> Unit) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density
    private val lightsView = LightsView(context)
    private val title = TextView(context).apply {
        textSize = 20f
        typeface = MEDIUM
        setTextColor(context.getColor(R.color.text))
        maxLines = 1
        isAccessibilityHeading = true
    }
    private val sections = mapOf(Page.CONNECTION to (R.drawable.ic_wifi to R.string.connection), Page.SETTINGS to (R.drawable.ic_settings to R.string.settings), Page.HELP to (R.drawable.ic_help to R.string.help))
        .map { (page, look) -> page to RowView(context, isSection = true).also { it.show(Row(page, context.getString(look.second), icon = look.first).onTap { onOpen(page) }) } }
    private val rows = column()
    private val scroll = ScrollView(context).apply { addView(rows) }
    private val clear = ImageButton(context).apply {
        setImageResource(R.drawable.ic_close)
        imageTintList = ColorStateList.valueOf(context.getColor(R.color.soft))
        background = touchable(context, null)
        contentDescription = context.getString(R.string.search_clear)
        visibility = GONE
        setOnClickListener { search.setText("") }
    }
    private val search: EditText = EditText(context).apply {
        hint = context.getString(R.string.search)
        textSize = 16f
        setTextColor(context.getColor(R.color.text))
        setHintTextColor(context.getColor(R.color.soft))
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        // Or the keyboard would take the whole screen when the phone lies on its side.
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        background = GradientDrawable().apply {
            cornerRadius = 6 * dp
            setColor(context.getColor(R.color.fill))
        }
        setPadding(px(12), 0, px(48), 0)
        compoundDrawablePadding = px(12)
        setCompoundDrawablesRelative(context.getDrawable(R.drawable.ic_search)?.apply { setBounds(0, 0, px(20), px(20)); setTint(context.getColor(R.color.soft)) }, null, null, null)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable) {
                clear.visibility = if (text.isEmpty()) GONE else VISIBLE
                scroll.scrollTo(0, 0)
                onSearch(text.toString())
            }
        })
        setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
    }
    private val searchBar = FrameLayout(context).apply {
        addView(search, LayoutParams(MATCH, px(48)))
        addView(clear, LayoutParams(px(48), px(48), Gravity.END))
        visibility = GONE
    }
    private val header = bar(R.drawable.ic_close, R.string.close, title, onClose)
    private val name = TextView(context).apply {
        textSize = 18f
        typeface = MEDIUM
        setTextColor(context.getColor(R.color.text))
        isAccessibilityHeading = true
    }

    /** Only goes back within the right half. The one at the top closes the menu. */
    private val nameBar = bar(R.drawable.ic_back, R.string.back, name, onBack).apply { visibility = GONE }
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(header, LinearLayout.LayoutParams(MATCH, px(HEADER_DP)))
        val pages = column().apply { for ((_, view) in sections) addView(view) }
        val below = LinearLayout(context).apply {
            // Wide enough for the words with large text, but never more than a third.
            addView(ScrollView(context).apply { addView(pages) }, LinearLayout.LayoutParams(0, MATCH, 3f))
            val right = column().apply {
                addView(nameBar, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(searchBar, LinearLayout.LayoutParams(MATCH, px(48)).apply { bottomMargin = px(4) })
                addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
            }
            addView(right, LinearLayout.LayoutParams(0, MATCH, 7f).apply { marginStart = px(24) })
        }
        addView(below, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }
    private var page: Page? = null

    /** How far each page was scrolled. */
    private val places = HashMap<Page?, Int>()

    init {
        setBackgroundColor(context.getColor(R.color.background))
        isClickable = true // Or touches would reach the controller below.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(content, LayoutParams(MATCH, MATCH))
        addView(lightsView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        lightsView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> lightsView.translationY = px(HEADER_DP) / 2 - lightsView.iconY }
        visibility = GONE
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val cutout = insets.displayCutout
        val left = cutout?.safeInsetLeft ?: 0
        val right = cutout?.safeInsetRight ?: 0
        val keyboard = keyboardOf(insets)
        // It leaves little room when the phone lies on its side, so that's for what was found.
        val bar = if (keyboardOf(rootWindowInsets ?: insets) > px(100)) GONE else VISIBLE
        header.visibility = bar
        lightsView.visibility = bar
        content.setPadding(px(16) + left, cutout?.safeInsetTop ?: 0, px(24) + right, keyboard)
        lightsView.translationX = -right.toFloat()
        return insets
    }

    @Suppress("DEPRECATION") // The replacement needs Android 11.
    private fun keyboardOf(insets: WindowInsets) =
        if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.ime()).bottom else insets.systemWindowInsetBottom

    fun showLights(lights: Lights, player: Int) = lightsView.show(lights, player)

    /**
     * @param title What's at the top.
     * @param name What the page is called. Screen readers also say it when the page opens.
     */
    fun show(page: Page, section: Page, title: String, name: String, new: List<Row>) {
        if (visibility != VISIBLE) visibility = VISIBLE
        if (this.title.text.toString() != title) this.title.text = title
        if (this.name.text.toString() != name) this.name.text = name
        if (page != this.page) {
            places[this.page] = scroll.scrollY
            // Going back leads to where the user was, and anything else starts at the top.
            val place = if (this.page?.parent == page) places[page] ?: 0 else 0
            this.page = page
            rows.removeAllViews()
            scroll.scrollTo(0, 0)
            if (place > 0) scroll.post { scroll.scrollTo(0, place) }
            if (page != Page.HELP) hideKeyboard() // Before the search is hidden, as it loses the focus then.
            nameBar.visibility = if (page == section) GONE else VISIBLE
            searchBar.visibility = if (page == Page.HELP) VISIBLE else GONE
            accessibilityPaneTitle = name
        }
        for ((which, view) in sections) view.isSelected = which == section
        rows.show(new)
    }

    fun hide() {
        if (visibility == GONE) return
        hideKeyboard()
        visibility = GONE
        page = null
        rows.removeAllViews()
        search.setText("")
    }

    private fun hideKeyboard() {
        if (!search.hasFocus()) return
        search.clearFocus()
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    private fun bar(icon: Int, description: Int, text: TextView, onTap: () -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        val button = ImageButton(context).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(context.getColor(R.color.text))
            background = touchable(context, null)
            contentDescription = context.getString(description)
            setOnClickListener { onTap() }
        }
        addView(button, LinearLayout.LayoutParams(px(48), px(48)))
        addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(8) })
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        const val HEADER_DP = 64
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    }
}

/** Shows these in a list of [RowView]s. */
fun LinearLayout.show(rows: List<Row>) {
    while (childCount > rows.size) removeViewAt(childCount - 1)
    for ((i, row) in rows.withIndex()) {
        if (i >= childCount) addView(RowView(context, isSection = false))
        (getChildAt(i) as RowView).show(row)
    }
}

val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

/** Lights up under a finger, and shows where a keyboard is. */
fun touchable(context: Context, fill: Int?): RippleDrawable {
    fun shape(color: Int) = GradientDrawable().apply {
        cornerRadius = 6 * context.resources.displayMetrics.density
        setColor(color)
    }
    return RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.line)), fill?.let { shape(context.getColor(it)) }, shape(-1))
}

/** @param isSection Whether it's in the list of pages, where rows are smaller and one is marked. */
private class RowView(context: Context, private val isSection: Boolean) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private val icon = ImageView(context)
    private val title = TextView(context).apply { typeface = MEDIUM }
    private val detail = TextView(context).apply { textSize = 13f }
    private val status = TextView(context).apply {
        textSize = 13f
        setPadding(0, px(4), 0, 0)
    }
    private val end = EndView(context)
    private val line = Paint().apply { color = context.getColor(R.color.line) }
    private var shown: Row? = null
    private var onTap: (() -> Unit)? = null

    init {
        setOnClickListener { onTap?.invoke() }
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(12), px(if (isSection) 8 else 10), px(12), px(if (isSection) 8 else 10))
        addView(icon, LayoutParams(px(if (isSection) 20 else 24), px(if (isSection) 20 else 24)).apply { marginEnd = px(16) })
        val text = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(title)
            addView(detail)
            addView(status)
        }
        addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(end, LayoutParams(px(44), px(24)).apply { marginStart = px(12) })
        setWillNotDraw(false)
        if (isSection) setSelected(false)
    }

    fun show(row: Row) {
        val before = shown
        // Another row took this place while a finger was on it, so the tap isn't meant for that.
        if (before != null && before.key != row.key && isPressed) isPressed = false
        onTap = row.onTap
        // Only if it's new, as screen readers are told about each change.
        if (isClickable != (row.onTap != null)) {
            isClickable = row.onTap != null
            isFocusable = row.onTap != null
        }
        if (row == before) return
        shown = row
        icon.visibility = if (row.icon == null) GONE else VISIBLE
        if (row.icon != null) {
            icon.setImageResource(row.icon)
            icon.imageTintList = ColorStateList.valueOf(context.getColor(if (isSection) sectionColor(isSelected) else row.iconColor))
        }
        title.text = row.title
        title.textSize = if (row.isNote && !row.isText) 14f else 16f
        title.typeface = if (row.isText) Typeface.DEFAULT else MEDIUM
        title.setTextColor(context.getColor(if (row.isText) R.color.text else if (row.isNote) row.color else if (isSection) sectionColor(isSelected) else if (row.isDim) R.color.light_off else R.color.text))
        detail.text = row.detail
        detail.visibility = if (row.detail == null) GONE else VISIBLE
        detail.setTextColor(context.getColor(row.color))
        status.text = row.status
        status.visibility = if (row.status == null) GONE else VISIBLE
        status.setTextColor(context.getColor(row.statusColor))
        end.show(row.end)
        minimumHeight = px(if (row.isNote && row.onTap == null) 0 else if (isSection) 44 else 56)
        if (!isSection) background = if (row.onTap == null) null else touchable(context, null)
        invalidate()
    }

    private fun sectionColor(isOpen: Boolean) = if (isOpen) R.color.text else R.color.soft

    override fun setSelected(selected: Boolean) {
        if (isSection && (background == null || selected != isSelected)) {
            background = touchable(context, if (selected) R.color.fill else null)
            title.setTextColor(context.getColor(sectionColor(selected)))
            icon.imageTintList = ColorStateList.valueOf(context.getColor(sectionColor(selected)))
        }
        if (selected != isSelected) super.setSelected(selected)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (isSection || shown?.isNote != false) return
        canvas.drawRect(0f, height - dp.coerceAtLeast(1f), width.toFloat(), height.toFloat(), line)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val end = shown?.end ?: return
        if (shown?.isDim == true && shown?.onTap == null) info.isEnabled = false
        info.className = when {
            shown?.onTap == null -> return
            end == End.ON || end == End.OFF -> Switch::class.java.name
            end == End.CHOSEN || end == End.NOT_CHOSEN -> RadioButton::class.java.name
            else -> Button::class.java.name
        }
        info.isCheckable = end != End.NONE && end != End.ARROW
        @Suppress("DEPRECATION") // The replacement needs Android 16.
        info.isChecked = end == End.ON || end == End.CHOSEN
    }

    private fun px(value: Int) = (value * dp).toInt()
}

/** Draws [End]. A screen reader hears it from the row. */
private class EndView(context: Context) : View(context) {
    private val icons = Icons(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val unit = resources.displayMetrics.density
    private var end = End.NONE

    fun show(new: End) {
        end = new
        visibility = if (new == End.NONE) GONE else VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val y = height / 2f
        val right = width.toFloat()
        val text = context.getColor(R.color.text)
        when (end) {
            End.NONE, End.NOT_CHOSEN -> Unit
            End.ARROW -> icons.draw(canvas, R.drawable.ic_next, right - 9 * unit, y, 18 * unit, context.getColor(R.color.soft))
            End.CHOSEN -> icons.draw(canvas, R.drawable.ic_check, right - 10 * unit, y, 20 * unit, text)
            End.ON, End.OFF -> {
                val isOn = end == End.ON
                val radius = 11 * unit
                paint.strokeWidth = 1.5f * unit
                paint.style = if (isOn) Paint.Style.FILL else Paint.Style.STROKE
                paint.color = if (isOn) text else context.getColor(R.color.ring)
                canvas.drawRoundRect(right - 41 * unit, y - radius, right - unit, y + radius, radius, radius, paint)
                paint.style = Paint.Style.FILL
                if (isOn) paint.color = context.getColor(R.color.background)
                canvas.drawCircle(if (isOn) right - 12 * unit else right - 30 * unit, y, 7 * unit, paint)
            }
        }
    }
}
