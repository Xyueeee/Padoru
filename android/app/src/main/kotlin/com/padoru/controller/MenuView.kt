package com.padoru.controller

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.padoru.core.Lights
import com.padoru.core.Page
import com.padoru.core.Profile
import com.padoru.core.Profiles
import kotlin.math.ceil

/** What's at the end of a row. */
enum class End { NONE, ARROW, CHOSEN, NOT_CHOSEN, ON, OFF }

/** The key of a note at the top of a page, about something that the user just did. */
const val NEWS = "news"

/**
 * One line of a page. Rows with the same content are equal, whatever a tap does, so that only what changed is drawn again.
 *
 * @property key Tells which one it is, as others can come and go above it.
 * @property color Of the icon and the [detail], or of the whole text of a note.
 * @property isDim Whether it can't work right now. The [detail] says why, so that stays readable.
 * @property isNote Whether it's only text, without a line below.
 * @property isHeader Whether it's the name of the rows below it, so that it's closer to those than to the ones above.
 * @property preview A layout to draw in place of the icon.
 * @property isText Whether that's what the page is about, so that it's easy to read.
 * @property isName Whether the [title] is a name, so that it stays on one line. Anything to read isn't.
 * @property hasIcons Whether to draw names in brackets in the [title] as icons, such as [save] for ic_save.
 * @property isPassing Whether this note is only there because of how things are set right now, so that it stands out from those that always are.
 * @property isMarked Whether it stands out, as it was picked elsewhere.
 * @property buttons More that can be done with it, as icons before the [end].
 * @property status How it's going, below the [detail]. Null if there's nothing to say.
 * @property swatch A colour to show in place of the [icon].
 * @property face What to write the [title] in, for a font to choose.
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
    val isHeader: Boolean = false,
    val isDim: Boolean = false,
    val isText: Boolean = false,
    val isName: Boolean = false,
    val hasIcons: Boolean = false,
    val isPassing: Boolean = false,
    val status: String? = null,
    val statusColor: Int = R.color.text,
    val preview: Profile? = null,
    val isMarked: Boolean = false,
    val buttons: List<Row> = emptyList(),
    val swatch: Int? = null,
    val face: Typeface? = null,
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
        keepOnOneLine()
        isAccessibilityHeading = true
    }
    private val sections = mapOf(Page.CONNECTION to (R.drawable.ic_wifi to R.string.connection), Page.LAYOUT to (R.drawable.ic_layout to R.string.layout), Page.MACROS to (R.drawable.ic_macro to R.string.macros), Page.SETTINGS to (R.drawable.ic_settings to R.string.settings), Page.HELP to (R.drawable.ic_help to R.string.help))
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
    private val search: EditText = textField(context, R.string.search, EditorInfo.IME_ACTION_SEARCH).apply {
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
    private val nameField = nameField(context, R.string.layout_name, { onName(it) }) { onNameDone() }.apply { visibility = GONE }

    /** For [Page.RENAME]: what the name is before, each change to it, and that it's done. */
    var nameBefore: () -> String = { "" }
    var onName: (String) -> Unit = {}
    var onNameDone: () -> Unit = {}
    private val searchBar = FrameLayout(context).apply {
        addView(search, LayoutParams(MATCH, px(48)))
        addView(clear, LayoutParams(px(48), px(48), Gravity.END))
        visibility = GONE
    }
    private val header = titleBar(context, R.drawable.ic_close, R.string.close, title, onClose)
    private val name = TextView(context).apply {
        textSize = 18f
        typeface = MEDIUM
        setTextColor(context.getColor(R.color.text))
        isAccessibilityHeading = true
    }

    /** Only goes back within the right half. The one at the top closes the menu. */
    private val nameBar = titleBar(context, R.drawable.ic_back, R.string.back, name, onBack).apply { visibility = GONE }
    private val pagesView = ScrollView(context)
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(header, LinearLayout.LayoutParams(MATCH, px(HEADER_DP)))
        val pages = column().apply { for ((_, view) in sections) addView(view) }
        val below = LinearLayout(context).apply {
            addView(pagesView.apply { addView(pages) }, LinearLayout.LayoutParams(0, MATCH))
            val right = column().apply {
                addView(nameBar, LinearLayout.LayoutParams(MATCH, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(searchBar, LinearLayout.LayoutParams(MATCH, px(48)).apply { bottomMargin = px(4) })
                addView(nameField, LinearLayout.LayoutParams(MATCH, px(48)).apply { bottomMargin = px(4) })
                addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
            }
            addView(right, LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = px(24) })
        }
        addView(below, LinearLayout.LayoutParams(MATCH, 0, 1f))
    }
    private var page: Page? = null

    /** How far each page was scrolled. */
    private val places = HashMap<Page?, Int>()

    /** What the page last said about something the user did. */
    private var news: String? = null

    init {
        setBackgroundColor(context.getColor(R.color.background))
        isClickable = true // Or touches would reach the controller below.
        isFocusable = false // Only what's in it, or a keyboard would mark all of it.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(content, LayoutParams(MATCH, MATCH))
        addView(lightsView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        lightsView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> lightsView.translationY = px(HEADER_DP) / 2 - lightsView.iconY }
        visibility = GONE
    }

    /** The list of pages takes a third, or what its words need with large text, as they'd be split otherwise. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val room = MeasureSpec.getSize(widthMeasureSpec) - content.paddingLeft - content.paddingRight - px(24)
        val needed = sections.maxOf { (_, view) -> view.neededWidth }
        pagesView.layoutParams.width = (room * 3 / 10).coerceAtLeast(needed).coerceAtMost(room / 2)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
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

    fun showLights(lights: Lights, player: Int) = lightsView.show(lights, player)

    /**
     * @param title What's at the top.
     * @param name What the page is called. Screen readers also say it when the page opens.
     */
    fun show(page: Page, section: Page, title: String, name: String, new: List<Row>) {
        if (visibility != VISIBLE) visibility = VISIBLE
        if (this.title.text.toString() != title) this.title.text = title
        if (this.name.text.toString() != name) {
            this.name.keepOnOneLine(page != Page.ANSWER)
            this.name.text = name
        }
        val isSame = page == this.page
        if (!isSame) {
            places[this.page] = scroll.scrollY
            // Going back leads to where the user was, and anything else starts at the top.
            val place = if (this.page?.parent == page) places[page] ?: 0 else 0
            this.page = page
            rows.removeAllViews()
            scroll.scrollTo(0, 0)
            if (place > 0) scroll.post { if (page == this.page) scroll.scrollTo(0, place) }
            if (page != Page.HELP) hideKeyboard() // Before the search is hidden, as it loses the focus then.
            nameBar.visibility = if (page == section) GONE else VISIBLE
            searchBar.visibility = if (page == Page.HELP) VISIBLE else GONE
            nameField.visibility = if (page == Page.RENAME) VISIBLE else GONE
            if (page == Page.RENAME) {
                nameField.setText(nameBefore())
                nameField.setSelection(nameField.length())
            }
            accessibilityPaneTitle = name
        }
        for ((which, view) in sections) view.isSelected = which == section
        rows.show(new)
        // It's at the top, and what the user tapped can be further down.
        val news = new.find { it.key == NEWS }?.title
        if (isSame && news != null && news != this.news) scroll.post { scroll.smoothScrollTo(0, 0) }
        this.news = news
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
        val field = listOf(search, nameField).find { it.hasFocus() } ?: return
        field.clearFocus()
        hideKeyboard(field)
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        const val HEADER_DP = 64
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    }
}

/** How much of the lower edge it takes. */
@Suppress("DEPRECATION") // The replacement needs Android 11.
fun keyboardOf(insets: WindowInsets) =
    if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.ime()).bottom else insets.systemWindowInsetBottom

private fun keyboard(of: View) = of.context.getSystemService(InputMethodManager::class.java)

fun showKeyboard(field: View) {
    keyboard(field).showSoftInput(field, 0)
}

fun hideKeyboard(field: View) {
    keyboard(field).hideSoftInputFromWindow(field.windowToken, 0)
}

/** Shows these in a list of [RowView]s. */
fun LinearLayout.show(rows: List<Row>) {
    while (childCount > rows.size) removeViewAt(childCount - 1)
    for ((i, row) in rows.withIndex()) {
        if (i >= childCount) addView(RowView(context, isSection = false))
        (getChildAt(i) as RowView).show(row, isFirst = i == 0)
    }
}

/** Only makes the rows that are in view. */
class RowList(context: Context) : ListView(context) {
    private var rows = emptyList<Row>()
    private val all = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(at: Int) = rows[at]
        override fun getItemId(at: Int) = at.toLong()
        override fun getView(at: Int, old: View?, parent: ViewGroup) = (old as? RowView ?: RowView(context, isSection = false)).apply { show(rows[at], isFirst = at == 0) }
    }

    init {
        divider = null
        selector = ColorDrawable(Color.TRANSPARENT) // The rows light up by themselves.
        itemsCanFocus = true
        adapter = all
    }

    fun show(new: List<Row>) {
        rows = new
        all.notifyDataSetChanged()
    }
}

val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
val ITALIC: Typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)

/** Lights up under a finger, and shows where a keyboard is. */
fun touchable(context: Context, fill: Int?): RippleDrawable {
    fun shape(color: Int) = GradientDrawable().apply {
        cornerRadius = 6 * context.resources.displayMetrics.density
        setColor(color)
    }
    return RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.line)), fill?.let { shape(context.getColor(it)) }, shape(-1))
}

/** @param name What it's for, also shown while it's empty. */
fun textField(context: Context, name: Int, action: Int) = EditText(context).apply {
    hint = context.getString(name)
    textSize = 16f
    setTextColor(context.getColor(R.color.text))
    setHintTextColor(context.getColor(R.color.soft))
    isSingleLine = true
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    // Or the keyboard would take the whole screen when the phone lies on its side.
    imeOptions = action or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
    background = GradientDrawable().apply {
        cornerRadius = 6 * resources.displayMetrics.density
        setColor(context.getColor(R.color.fill))
    }
}

/** @param name What gets the name, also shown while it's empty. */
fun nameField(context: Context, name: Int, onChange: (String) -> Unit, onDone: () -> Unit) = textField(context, name, EditorInfo.IME_ACTION_DONE).apply {
    val side = (12 * resources.displayMetrics.density).toInt()
    setPadding(side, 0, side, 0)
    minHeight = 4 * side
    filters = arrayOf(InputFilter.LengthFilter(Profiles.LONGEST))
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(text: Editable) = onChange(text.toString())
    })
    setOnEditorActionListener { _, _, _ -> onDone(); true }
}

/** Its name shows up when it's held. */
fun iconButton(context: Context, icon: Int, name: String, onTap: () -> Unit) = ImageButton(context).apply {
    setImageResource(icon)
    imageTintList = ColorStateList.valueOf(context.getColor(R.color.text))
    background = touchable(context, null)
    contentDescription = name
    tooltipText = name
    setOnClickListener { onTap() }
}

/** Longer text moves through the line. If Android's switch for animations is off, it gets more lines instead, so that all of it can be read. */
fun TextView.keepOnOneLine(isOn: Boolean = true) {
    val moves = isOn && ValueAnimator.areAnimatorsEnabled()
    if (isSingleLine == moves) return
    isSingleLine = moves
    ellipsize = if (moves) TextUtils.TruncateAt.MARQUEE else null
    marqueeRepeatLimit = -1
    isHorizontalFadingEdgeEnabled = moves
    isSelected = moves // It only moves then.
}

/** A button and the name of what's below. */
fun titleBar(context: Context, icon: Int, description: Int, title: TextView, onTap: () -> Unit) = LinearLayout(context).apply {
    fun px(value: Int) = (value * resources.displayMetrics.density).toInt()
    gravity = Gravity.CENTER_VERTICAL
    addView(iconButton(context, icon, context.getString(description), onTap), LinearLayout.LayoutParams(px(48), px(48)))
    addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(8) })
}

/** @param isSection Whether it's in the list of pages, where rows are smaller and one is marked. */
private class RowView(context: Context, private val isSection: Boolean) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private val icon = ImageView(context)
    private val preview = PreviewView(context)
    private val title = TextView(context).apply { typeface = MEDIUM }
    private val detail = TextView(context).apply { textSize = 13f }
    private val status = TextView(context).apply {
        textSize = 13f
        setPadding(0, px(4), 0, 0)
    }
    private val buttons = LinearLayout(context)
    private val end = EndView(context)
    private val line = Paint().apply { color = context.getColor(R.color.line) }
    private var shown: Row? = null

    /** The same as what's shown, but maybe with something else to do. */
    private var latest: Row? = null
    private var onTap: (() -> Unit)? = null

    init {
        setOnClickListener { onTap?.invoke() }
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(12), px(if (isSection) 8 else 10), px(12), px(if (isSection) 8 else 10))
        addView(icon, LayoutParams(px(if (isSection) 20 else 24), px(if (isSection) 20 else 24)).apply { marginEnd = px(16) })
        if (!isSection) addView(preview, LayoutParams(px(PreviewView.WIDTH), px(PreviewView.HEIGHT)).apply { marginEnd = px(16) })
        val text = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(title)
            addView(detail)
            addView(status)
        }
        addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(buttons)
        addView(end, LayoutParams(px(44), px(24)).apply { marginStart = px(12) })
        setWillNotDraw(false)
        if (isSection) setSelected(false)
    }

    /** For the title in one line. Only right for sections. */
    val neededWidth get() = ceil(title.paint.measureText(title.text.toString())).toInt() + px(20 + 16 + 2 * 12 + 2)

    fun show(row: Row, isFirst: Boolean = false) {
        // A header is closer to what it's the header of.
        if (!isSection) setPadding(px(12), px(if (!row.isHeader) 10 else if (isFirst) 4 else 24), px(12), px(if (row.isHeader) 4 else 10))
        isAccessibilityHeading = row.isHeader
        val before = shown
        // Another row took this place while a finger was on it, so the tap isn't meant for that.
        if (before != null && before.key != row.key && isPressed) isPressed = false
        onTap = row.onTap
        latest = row
        // Only if it's new, as screen readers are told about each change.
        if (isClickable != (row.onTap != null)) {
            isClickable = row.onTap != null
            isFocusable = row.onTap != null
        }
        if (row == before) return
        shown = row
        icon.visibility = if (row.icon == null && row.swatch == null) GONE else VISIBLE
        if (row.icon != null) {
            icon.setImageResource(row.icon)
            icon.imageTintList = ColorStateList.valueOf(context.getColor(if (isSection) sectionColor(isSelected) else row.iconColor))
        }
        if (row.swatch != null) {
            icon.setImageDrawable(swatch(context, row.swatch))
            icon.imageTintList = null
        }
        preview.visibility = if (row.preview == null) GONE else VISIBLE
        row.preview?.let(preview::show)
        title.keepOnOneLine(row.isName)
        title.text = if (row.hasIcons) withIcons(context, row.title) else row.title
        title.textSize = if (row.isHeader || row.isNote && !row.isText) 14f else 16f
        title.setLineSpacing(if (row.hasIcons) 6 * dp else 0f, 1f) // The icons are as high as a line.
        title.typeface = if (row.isPassing) ITALIC else if (row.isText) Typeface.DEFAULT else row.face ?: MEDIUM
        title.setTextColor(context.getColor(if (row.isText) R.color.text else if (row.isNote || row.isHeader) row.color else if (isSection) sectionColor(isSelected) else if (row.isDim) R.color.light_off else R.color.text))
        detail.text = row.detail
        detail.visibility = if (row.detail == null) GONE else VISIBLE
        detail.setTextColor(context.getColor(row.color))
        status.text = row.status
        status.visibility = if (row.status == null) GONE else VISIBLE
        status.setTextColor(context.getColor(row.statusColor))
        if (before?.buttons.orEmpty() != row.buttons) {
            while (buttons.childCount > row.buttons.size) buttons.removeViewAt(buttons.childCount - 1)
            for ((i, it) in row.buttons.withIndex()) {
                if (i >= buttons.childCount) buttons.addView(iconButton(context, it.icon ?: continue, it.title) { latest?.buttons?.getOrNull(i)?.onTap?.invoke() }, LayoutParams(px(40), px(44)))
                buttons.getChildAt(i).isEnabled = !it.isDim
                (buttons.getChildAt(i) as ImageView).imageTintList = ColorStateList.valueOf(context.getColor(if (it.isDim) R.color.light_off else R.color.soft))
            }
        }
        (end.layoutParams as LayoutParams).run {
            width = px(if (row.buttons.isEmpty()) 44 else 24)
            marginStart = px(if (row.buttons.isEmpty()) 12 else 4)
        }
        end.show(row.end)
        minimumHeight = px(if ((row.isNote || row.isHeader) && row.onTap == null) 0 else if (isSection) 44 else 56)
        if (!isSection) background = if (row.onTap == null) null else touchable(context, if (row.isMarked) R.color.fill else null)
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
        if (isSection || shown?.let { it.isNote || it.isHeader } != false) return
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
