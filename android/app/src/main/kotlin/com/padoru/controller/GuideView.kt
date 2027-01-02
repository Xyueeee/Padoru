package com.padoru.controller

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * One step of the guide.
 *
 * @property key Tells which one it is, as the rest can change while it's open.
 * @property number Which of the three steps it is.
 * @property scene The drawing, or null to have the whole width for the [rows].
 * @property code To type in on the PC, if that's what this is about.
 * @property note What's being waited for.
 * @property action What the button says, or null for none.
 * @property isAgain Whether it was opened from Help, so that it can always go back there.
 */
data class GuidePage(
    val key: Any,
    val number: Int,
    val title: String,
    val heading: String,
    val text: String,
    val scene: GuidePicture.Scene? = null,
    val code: String = "",
    val note: String = "",
    val rows: List<Row> = emptyList(),
    val action: String? = null,
    val isAgain: Boolean = false,
) {
    var onAction: () -> Unit = {}
}

/** The guide of the first start, over the controller. Laid out like the guides of the PC app: a drawing, the step, and what to do. */
class GuideView(context: Context, onBack: () -> Unit, onSkip: () -> Unit) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density
    private val back = ImageButton(context).apply {
        setImageResource(R.drawable.ic_back)
        imageTintList = ColorStateList.valueOf(context.getColor(R.color.text))
        background = touchable(context, null)
        contentDescription = context.getString(R.string.back)
        setOnClickListener { onBack() }
    }
    private val title = label(20f, R.color.text, isBold = true).apply { keepOnOneLine() }
    private val skip = button(R.color.soft, null).apply {
        text = context.getString(R.string.skip)
        setOnClickListener { onSkip() }
    }
    private val picture = GuidePicture(context)
    private val panel = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            cornerRadius = 6 * dp
            setColor(context.getColor(R.color.raised))
        }
        setPadding(px(16), px(16), px(16), px(16))
        addView(picture, LayoutParams(MATCH, MATCH))
    }
    private val count = label(13f, R.color.soft)
    private val heading = label(22f, R.color.text, isBold = true).apply { isAccessibilityHeading = true }
    private val code = label(40f, R.color.text, isBold = true)
    private val text = label(15f, R.color.text)
    private val note = label(13f, R.color.soft).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    private val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val action = button(R.color.background, R.color.text)
    private val scroll = ScrollView(context)
    private val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private var shown: GuidePage? = null

    init {
        setBackgroundColor(context.getColor(R.color.background))
        isClickable = true // Or touches would reach the controller below.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(back, LinearLayout.LayoutParams(px(48), px(48)))
            addView(title, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = px(8) })
            addView(skip, LinearLayout.LayoutParams(WRAP, px(48)))
        }
        val words = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, px(16))
            for ((view, above) in listOf(count to 0, heading to 4, code to 4, text to 4, note to 8, rows to 8)) add(view, above)
            addView(action, LinearLayout.LayoutParams(WRAP, px(48)).apply { topMargin = px(16) })
        }
        // In the middle if there's room, as the drawing is.
        scroll.isFillViewport = true
        scroll.addView(words.apply { gravity = Gravity.CENTER_VERTICAL })
        val below = LinearLayout(context).apply {
            addView(panel, LinearLayout.LayoutParams(0, MATCH, 1f).apply { bottomMargin = px(16); marginEnd = px(24) })
            addView(scroll, LinearLayout.LayoutParams(0, MATCH, 1f))
        }
        content.addView(header, LinearLayout.LayoutParams(MATCH, px(64)))
        content.addView(below, LinearLayout.LayoutParams(MATCH, 0, 1f))
        addView(content, LayoutParams(MATCH, MATCH))
        visibility = GONE
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val cutout = insets.displayCutout
        content.setPadding(px(24) + (cutout?.safeInsetLeft ?: 0), cutout?.safeInsetTop ?: 0, px(24) + (cutout?.safeInsetRight ?: 0), 0)
        return insets
    }

    fun show(page: GuidePage) {
        val before = shown
        shown = page // Also if it looks the same, as what a tap does can be new.
        action.setOnClickListener { page.onAction() }
        rows.show(page.rows)
        if (page == before) return
        if (page.key != before?.key) {
            scroll.scrollTo(0, 0)
            accessibilityPaneTitle = page.heading
        }
        back.visibility = if (page.number > 1 || page.isAgain) VISIBLE else GONE
        skip.setText(if (page.isAgain) R.string.close else R.string.skip)
        title.text = page.title
        panel.visibility = if (page.scene == null) GONE else VISIBLE
        page.scene?.let { picture.show(it, page.code) }
        count.text = context.getString(R.string.guide_count, page.number)
        heading.put(page.heading)
        code.put(page.code)
        text.put(page.text)
        note.put(page.note)
        action.put(page.action.orEmpty())
    }

    /** Only if it's new, as screen readers are told about each change. */
    private fun TextView.put(what: String) {
        if (text.toString() != what) {
            text = what
            // The width changes with the drawing, and Android would take the height that it measured for the text before.
            requestLayout()
        }
        visibility = if (what.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun LinearLayout.add(view: View, above: Int) = addView(view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = px(above) })

    private fun label(size: Float, color: Int, isBold: Boolean = false) = TextView(context).apply {
        textSize = size
        setTextColor(context.getColor(color))
        if (isBold) typeface = MEDIUM
    }

    private fun button(color: Int, fill: Int?) = Button(context, null, 0).apply {
        gravity = Gravity.CENTER
        textSize = 15f
        typeface = MEDIUM
        setTextColor(context.getColor(color))
        setPadding(px(20), 0, px(20), 0)
        background = touchable(context, fill)
    }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
    }
}
