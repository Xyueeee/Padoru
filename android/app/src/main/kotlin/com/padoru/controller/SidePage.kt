package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.padoru.core.Area
import com.padoru.core.Box
import com.padoru.core.Editor
import com.padoru.core.Presets
import com.padoru.core.Profile
import com.padoru.core.Touched

/** Which part of the connection's [StatusView] a preview has. */
enum class Shown { NOT, IN_PLACE, ALONE }

/**
 * What's on a [SidePage].
 *
 * @property preview What's drawn on the right.
 * @property above What's needed besides rows. It stays as it is while it's the same.
 * @property isTrial Whether the preview can be touched, to try it out.
 * @property numbers For each item of the preview, what's written next to it. Null or not there for nothing.
 * @property runs What starts and stops what's [below], as icons right above it.
 * @property below What's on the right below the preview.
 * @property belowShare How high that is, compared to the preview.
 * @property hasPreview Whether that's there. Otherwise, [below] has all the room.
 * @property marked What the preview points out.
 * @property startsAt Which row to have in view when it opens, for a long list.
 * @property actions What's clear without words, as icons next to the title.
 */
class Side(val title: String, val rows: List<Row>, val preview: Profile, val above: View? = null, val actions: List<Row> = emptyList(), val status: Shown = Shown.IN_PLACE, val isTrial: Boolean = true, val numbers: List<Int?> = emptyList(), val runs: List<Row> = emptyList(), val below: View? = null, val hasPreview: Boolean = true, val marked: Touched = Touched(), val startsAt: Int? = null, val belowShare: Float = 1f)

/** A page over the editor, like those of the menu: what can be done on the left, and how it looks on the right. */
@SuppressLint("ViewConstructor")
class SidePage(context: Context, onBack: () -> Unit) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private val title = TextView(context).apply {
        textSize = 20f
        typeface = MEDIUM
        setTextColor(context.getColor(R.color.text))
        keepOnOneLine()
        isAccessibilityHeading = true
    }
    private val bar = titleBar(context, R.drawable.ic_back, R.string.back, title, onBack)
    private val actions = IconBar(context)
    private val head = FrameLayout(context)
    private val rows = column()
    private val scroll = ScrollView(context).apply { addView(column().apply { addView(head); addView(rows) }) }

    /** For more rows than would be quick to make at once. */
    private val list = RowList(context)
    private val stage = Stage(context)
    private val runs = IconBar(context, 40)
    private val upper = LinearLayout(context).apply {
        addView(runs, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.BOTTOM })
        addView(stage, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
    }
    private val right = column().apply { addView(upper, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)) }

    /** Called when it opens or closes. */
    var onOpen: ((Boolean) -> Unit)? = null
    val lights get() = stage.status.lights

    init {
        setBackgroundColor(context.getColor(R.color.background))
        isClickable = true // Or touches would reach the editor below.
        isFocusable = false // Only what's in it, or a keyboard would mark all of it.
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val left = column().apply {
            addView(bar.apply { addView(actions) }, LayoutParams(LayoutParams.MATCH_PARENT, px(64)))
            addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
        addView(left, LayoutParams(0, LayoutParams.MATCH_PARENT, 45f))
        addView(right, LayoutParams(0, LayoutParams.MATCH_PARENT, 55f).apply { marginStart = px(24 - INSET) })
        visibility = GONE
    }

    val isOpen get() = visibility == VISIBLE

    /** @param area The screen that the preview is a small copy of. */
    fun show(side: Side, area: Area) {
        // Two pages in a row can have the same title, as with a colour and all the others.
        val isOther = !isOpen || title.text.toString() != side.title || head.getChildAt(0) !== side.above
        if (isOther) {
            scroll.scrollTo(0, 0)
            // Once the rows are there.
            side.startsAt?.let { at -> scroll.post { rows.getChildAt(at)?.let { scroll.scrollTo(0, it.top - (scroll.height - it.height) / 2) } } }
        }
        if (title.text.toString() != side.title) title.text = side.title // Or a long one would start again with every change.
        accessibilityPaneTitle = side.title
        if (head.getChildAt(0) !== side.above) {
            head.removeAllViews()
            side.above?.let(head::addView)
        }
        actions.show(side.actions)
        runs.show(side.runs)
        val inset = if (side.runs.isEmpty()) px(INSET) else 0
        (stage.layoutParams as LayoutParams).let { if (it.marginStart != inset) stage.layoutParams = it.apply { marginStart = inset } } // Only setting them makes Android look at it.
        val isLong = side.above == null && side.rows.size > LONG
        scroll.visibility = if (isLong) GONE else VISIBLE
        list.visibility = if (isLong) VISIBLE else GONE
        rows.show(if (isLong) emptyList() else side.rows)
        list.show(if (isLong) side.rows else emptyList())
        if (isLong && isOther) list.setSelectionFromTop(side.startsAt ?: 0, if (side.startsAt == null) 0 else px(96))
        stage.show(side, area)
        upper.visibility = if (side.hasPreview) VISIBLE else GONE
        if (right.getChildAt(1) !== side.below) {
            if (right.childCount > 1) right.removeViewAt(1)
            (upper.layoutParams as LayoutParams).topMargin = if (side.below == null) 0 else px(16)
            side.below?.let { right.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { marginStart = px(INSET); topMargin = px(8); bottomMargin = px(16) }) }
        }
        (side.below?.layoutParams as? LayoutParams)?.takeIf { it.weight != side.belowShare }?.let {
            it.weight = side.belowShare
            right.requestLayout()
        }
        if (isOpen) return
        visibility = VISIBLE
        onOpen?.invoke(true)
    }

    /** Scrolls to a row, unless it's in view. */
    fun reveal(at: Int) {
        if (list.visibility == VISIBLE) {
            if (at !in list.firstVisiblePosition + 1 until list.lastVisiblePosition) list.setSelectionFromTop(at, px(96))
            return
        }
        val row = rows.getChildAt(at) ?: return
        if (row.top < scroll.scrollY || row.bottom > scroll.scrollY + scroll.height) scroll.smoothScrollTo(0, row.top - (scroll.height - row.height) / 2)
    }

    /** After a row moved, so that it's still below the finger. */
    fun follow(by: Int) {
        val height = (if (list.visibility == VISIBLE) list.getChildAt(0) else rows.getChildAt(0))?.height ?: return
        if (list.visibility == VISIBLE) list.scrollListBy(by * height) else scroll.scrollBy(0, by * height)
    }

    /** Points something else out on the preview, see [Side.marked]. */
    fun mark(what: Touched) = stage.mark(what)

    fun close() {
        visibility = GONE
        stage.letGo()
        head.removeAllViews()
        rows.removeAllViews()
        list.show(emptyList())
        onOpen?.invoke(false)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val cutout = insets.displayCutout
        setPadding(px(16) + (cutout?.safeInsetLeft ?: 0), 0, px(24) + (cutout?.safeInsetRight ?: 0), keyboardOf(insets))
        return insets
    }

    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        const val LONG = 40

        /** From the edge of an icon's button to what's drawn, so that it's in line with what's below. */
        const val INSET = 15
    }
}

/** Actions that are clear without words. */
private class IconBar(context: Context, private val eachDp: Int = 48) : LinearLayout(context) {
    private var shown = emptyList<Row>()

    fun show(new: List<Row>) {
        if (new == shown) return
        shown = new
        removeAllViews()
        val dp = resources.displayMetrics.density
        for (action in new) addView(
            iconButton(context, action.icon ?: continue, action.title) { action.onTap?.invoke() }.apply {
                isEnabled = !action.isDim
                if (action.isDim) imageTintList = ColorStateList.valueOf(context.getColor(R.color.light_off))
            },
            LayoutParams((eachDp * dp).toInt(), (48 * dp).toInt()),
        )
    }
}

/** A small screen with a layout on it, drawn as it is while playing. */
private class Stage(context: Context) : FrameLayout(context) {
    private val pad = PadView(context, Presets.STANDARD).apply { onFelt = (context.applicationContext as PadoruApp).vibrate::press }
    private var profile = Presets.STANDARD
    private var area = Area(2f, 1f)
    private var shown = Shown.NOT

    /** In its real size and then made smaller, as its text and icons have a smallest size. */
    val status = StatusView(context).apply {
        say(context.getString(R.string.sample_words))
        pivotX = 0f
        pivotY = 0f
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val dp = resources.displayMetrics.density
        fun rounded() = GradientDrawable().apply { cornerRadius = 12 * dp }
        pad.background = rounded()
        pad.clipToOutline = true
        pad.foreground = rounded().apply { setStroke(dp.toInt().coerceAtLeast(1), context.getColor(R.color.line)) }
        addView(pad, LayoutParams(0, 0, Gravity.CENTER))
        addView(status, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.LEFT))
    }

    /** @param on The screen this is a copy of, where the camera leaves room. */
    fun show(side: Side, on: Area) {
        pad.isTrial = side.isTrial
        pad.macros = (context.applicationContext as PadoruApp).macros.byId
        pad.profile = side.preview
        pad.numbers = side.numbers
        pad.marked = side.marked
        profile = side.preview
        status.lights.style = profile.lightsStyle
        status.lights.hasNumber = profile.showsPlayer
        area = Area(on.width, on.height)
        shown = side.status
        status.visibility = if (shown == Shown.NOT) GONE else VISIBLE
        requestLayout()
    }

    fun mark(what: Touched) {
        pad.marked = what
    }

    /** The page is gone, maybe with a finger still on it. */
    fun letGo() = pad.releaseAll()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val ratio = area.width / area.height
        val width = minOf(MeasureSpec.getSize(widthMeasureSpec).toFloat(), MeasureSpec.getSize(heightMeasureSpec) * ratio)
        pad.layoutParams.width = width.toInt()
        pad.layoutParams.height = (width / ratio).toInt()
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        status.measure(MeasureSpec.makeMeasureSpec(area.width.toInt(), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(area.height.toInt(), MeasureSpec.AT_MOST))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val scale = pad.width / area.width * if (shown == Shown.ALONE) Editor.ZOOM else 1f
        status.scaleX = scale
        status.scaleY = scale
        if (shown == Shown.ALONE) {
            status.translationX = (width - status.width * scale) / 2
            status.translationY = (height - status.height * scale) / 2
            // Where it's drawn on this small screen, not where it is in the layout.
            val halfWidth = status.width * scale / 2
            val halfHeight = status.height * scale / 2
            val (x, y) = pad.width / 2f to pad.height / 2f
            status.standOn(profile.look, Area(pad.width.toFloat(), pad.height.toFloat()), Box(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight))
        } else {
            status.place(profile, area)
            status.translationX = pad.left + status.translationX * scale
            status.translationY = pad.top + status.translationY * scale
        }
    }

    /** The camera isn't on this screen. */
    override fun dispatchApplyWindowInsets(insets: WindowInsets) = insets
}
