package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import com.padoru.core.Action
import com.padoru.core.Anchor
import com.padoru.core.Box
import com.padoru.core.Dpad
import com.padoru.core.GamepadState
import com.padoru.core.Item
import com.padoru.core.Light
import com.padoru.core.Lights
import com.padoru.core.LightsStyle
import com.padoru.core.Look
import com.padoru.core.Place
import com.padoru.core.Preset
import com.padoru.core.Profile
import com.padoru.core.Touched
import com.padoru.core.with
import kotlin.math.sqrt

/**
 * Something to choose that's easier to see than to read.
 *
 * @property items What's drawn on it, by the same code as on the controller.
 * @property look The layout's.
 * @property isPressed Whether it's drawn as while it's pressed.
 * @property lights If it's about the connection icons instead.
 */
data class Tile(val name: String, val items: List<Item>, val look: Look, val extra: Profile? = null, val isChosen: Boolean, val lights: LightsStyle? = null, val hasNumber: Boolean = true, val isPressed: Boolean = false) {
    var onTap: () -> Unit = {}

    fun onTap(what: () -> Unit) = apply { onTap = what }
}

/** @property title Null if the page's own says it. */
data class Tiles(val title: String?, val all: List<Tile>)

/** As if all of them were pressed. */
fun pressing(items: List<Item>) = Touched(
    items.map { it.action }.filter { it in Action.PRESSED }.fold(GamepadState()) { state, it -> state.with(it) }.let { state -> if (items.any { it.action == Action.DirectionPad }) state.copy(dpad = Dpad.UP) else state },
    extras = items.mapNotNull { (it.action as? Action.Extra)?.number }.toSet(),
)

/**
 * Groups of [Tile]s, as many beside each other as there's room for.
 *
 * @param isLarge For a page that has nothing else, so that it doesn't look empty.
 */
@SuppressLint("ViewConstructor")
class TilesView(context: Context, private val isForLights: Boolean = false, private val isLarge: Boolean = false) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density
    private var shown = emptyList<Tiles>()
    private var columns = 0
    private var tiles = emptyList<TileView>()

    init {
        orientation = VERTICAL
        setPadding(px(4), 0, 0, px(8))
    }

    fun show(new: List<Tiles>) {
        val isSame = new.map { it.title to it.all.size } == shown.map { it.title to it.all.size } && tiles.isNotEmpty()
        shown = new
        if (isSame) fill() else build()
    }

    /** Only what changed is drawn again. */
    private fun fill() = tiles.zip(shown.flatMap { it.all }) { view, tile -> view.show(tile) }

    private fun build() {
        removeAllViews()
        if (columns == 0) return
        val made = mutableListOf<TileView>()
        for (group in shown) {
            if (group.title != null) addView(TextView(context).apply {
                text = group.title
                textSize = 14f
                typeface = MEDIUM
                setTextColor(context.getColor(R.color.soft))
                setPadding(px(8), px(if (made.isEmpty()) 4 else 16), 0, px(6))
                isAccessibilityHeading = true
            })
            for (line in group.all.chunked(columns)) addView(LinearLayout(context).apply {
                isBaselineAligned = false
                for (i in 0 until columns) {
                    val view = if (i < line.size) TileView(context, isForLights, if (isLarge) 1.6f else 1f).also(made::add) else null
                    addView(view ?: FrameLayout(context), LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { setMargins(px(2), px(2), px(2), px(2)) })
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        tiles = made
        fill()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val new = ((w - paddingLeft) / px(if (isForLights) LIGHTS_DP else if (isLarge) LARGE_DP else EACH_DP)).coerceIn(2, 6)
        if (new == columns) return
        columns = new
        post(::build) // Android ignores new views while it's still laying out.
    }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        /** The least that a name needs, with the room between two of them. */
        const val EACH_DP = 74
        const val LIGHTS_DP = 150
        const val LARGE_DP = 115
    }
}

private class TileView(context: Context, isForLights: Boolean, scale: Float) : LinearLayout(context) {
    private val wide = WIDTH * scale
    private val high = HEIGHT * scale
    private val dp = resources.displayMetrics.density
    private val pad = PadView(context, EMPTY).apply {
        leastLine = 1.2f * dp
        background = GradientDrawable().apply { cornerRadius = 6 * dp }
        clipToOutline = true
    }

    /** As they are while playing over Wi-Fi. */
    private val lights = if (isForLights) LightsView(context).apply {
        fixedUnit = 2.5f * dp
        show(Lights(Light.USE, Light.READY, Light.OFF), player = 1)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    } else null
    private val name = TextView(context).apply {
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(context.getColor(R.color.text))
    }
    private var tile: Tile? = null
    private val ground = Ground(context)
    private val pictures = (context.applicationContext as PadoruApp).pictures
    private val onPicture = ::color

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(px(3), px(6), px(3), px(6))
        isFocusable = true
        pad.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (lights == null) addView(pad, LayoutParams((wide * dp).toInt(), (high * dp).toInt()))
        else addView(FrameLayout(context).apply { addView(pad); addView(lights, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER)) }, LayoutParams(LayoutParams.MATCH_PARENT, px(HEIGHT)))
        addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = px(2) })
        setOnClickListener { tile?.onTap?.invoke() }
    }

    fun show(new: Tile) {
        val before = tile
        tile = new
        if (new == before) return
        name.text = new.name
        if (new.lights != null) lights?.style = new.lights
        lights?.hasNumber = new.hasNumber
        pad.profile = (new.extra ?: EMPTY).copy(id = "tile", items = placed(new.items), look = new.look)
        pad.marked = if (new.isPressed) pressing(new.items) else Touched()
        color()
        if (before?.isChosen == new.isChosen) return
        isSelected = new.isChosen
        background = touchable(context, null).let { touched ->
            // Only a line, as a grey button would be hard to see on grey.
            if (!new.isChosen) touched else LayerDrawable(arrayOf(touched, GradientDrawable().apply {
                cornerRadius = 6 * dp
                setColor(Color.TRANSPARENT)
                setStroke(px(2), context.getColor(R.color.text))
            }))
        }
    }

    /** One in the middle, or those of a diamond where they belong. */
    private fun placed(items: List<Item>): List<Item> {
        val unit = Profile.unit(wide * dp, high * dp)
        val middle = Profile.HEIGHT - high * dp / unit / 2
        return items.map { item ->
            val (x, y, size) = if (items.size == 1) Triple(0f, 0f, ALONE) else FACE.getValue(item.action).let { (x, y) -> Triple(x * APART, y * APART, TOGETHER) }
            val old = item.place
            val scale = if (items.size > 1) 1f else size / sqrt(old.halfWidth * old.halfHeight)
            val place = if (items.size > 1) Place(Anchor.CENTER, x, middle + y, size) else old.copy(anchor = Anchor.CENTER, x = 0f, y = middle, halfWidth = old.halfWidth * scale, halfHeight = old.halfHeight * scale)
            item.copy(place = place)
        }
    }

    /** The connection icons are on what's behind them in the layout. */
    private fun color() {
        val look = tile?.look ?: return
        if (lights == null || pad.width == 0) return
        val (w, h) = pad.width.toFloat() to pad.height.toFloat()
        lights.palette = ground.contextAt(look, w, h, Box(w * 0.2f, h * 0.2f, w * 0.8f, h * 0.8f))
        lights.isOnPicture = look.ground != null && look.ground != Look.BLACK && look.ground != Look.WHITE
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        color()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pictures.listen(onPicture)
    }

    override fun onDetachedFromWindow() {
        pictures.forget(onPicture)
        super.onDetachedFromWindow()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = RadioButton::class.java.name
        info.contentDescription = tile?.name
        info.isCheckable = true
        @Suppress("DEPRECATION") // The replacement needs Android 16.
        info.isChecked = tile?.isChosen == true
    }

    private fun px(value: Int) = (value * dp).toInt()

    private companion object {
        val EMPTY = Profile("tile", "", Preset.EMPTY, emptyList())
        const val WIDTH = 64
        const val HEIGHT = 44

        // In layout units.
        const val ALONE = 38f
        const val TOGETHER = 19f
        const val APART = 36f
        val FACE: Map<Action, Pair<Float, Float>> = Look.FACE.zip(listOf(0f to 1f, 1f to 0f, -1f to 0f, 0f to -1f)).toMap()
    }
}
