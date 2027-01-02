package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import com.padoru.core.Action
import com.padoru.core.Anchor
import com.padoru.core.Area
import com.padoru.core.Box
import com.padoru.core.Control
import com.padoru.core.Corners
import com.padoru.core.Fit
import com.padoru.core.Item
import com.padoru.core.Look
import com.padoru.core.Picture
import com.padoru.core.Place
import com.padoru.core.Preset
import com.padoru.core.Presets
import com.padoru.core.Profile
import com.padoru.core.Steering
import kotlin.math.abs
import kotlin.math.min

/**
 * Chooses which part of a picture is seen. What it's for stays in the middle as it will look, and the rest of the picture is
 * dim around it. One finger moves the picture, and two make it larger or smaller.
 *
 * @param onChange Also called while fingers are on it, and then once more when they're gone.
 */
@SuppressLint("ViewConstructor")
class PictureView(context: Context, private val onChange: (Picture, isDone: Boolean) -> Unit) : FrameLayout(context) {
    private val dp = resources.displayMetrics.density
    private val pictures = (context.applicationContext as PadoruApp).pictures
    private val onPicture: () -> Unit = { invalidate() }
    private val pad = PadView(context, Presets.STANDARD)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp
        setShadowLayer(2 * dp, 0f, 0f, Look.BLACK)
        color = Look.WHITE
    }
    private val dim = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 90 }
    private val all = RectF()
    private val cross = Path()
    private val upright = Path()
    private val rim = GradientDrawable().apply { cornerRadius = 12 * dp; setStroke(dp.toInt().coerceAtLeast(1), context.getColor(R.color.line)) }

    private val behind = GradientDrawable().apply { cornerRadius = 12 * dp }

    private var picture: Picture? = null
    private var layout = Presets.STANDARD
    private var which = emptyList<Item>()

    /** For what's behind the whole controller: the screen. Null for buttons. */
    private var screen: Area? = null
    private var isAround = false
    private var frame = Box(0f, 0f, 1f, 1f)
    private var others = emptyList<Control>()

    private var lastX = 0f
    private var lastY = 0f
    private var fingers = 0
    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            change { now, width, height -> now.zoomed(now.zoom * detector.scaleFactor, frame, width, height) }
            return true
        }
    }).apply { isQuickScaleEnabled = false }

    init {
        background = behind
        clipToOutline = true
        foreground = rim
        contentDescription = context.getString(R.string.picture_place)
        pad.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(pad)
        setWillNotDraw(false)
    }

    /**
     * @param which The buttons that have it. The first is drawn, and the shapes of some others are lines around it.
     * @param screen If it's behind all of them instead.
     * @param isAround Whether it's for what a stick moves in, and not for what moves.
     */
    fun show(new: Picture, layout: Profile, which: List<Item>, screen: Area?, isAround: Boolean) {
        this.isAround = isAround
        picture = new
        this.layout = layout
        this.which = which
        this.screen = screen
        arrange()
    }

    private fun arrange() {
        if (width == 0 || height == 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        val screen = screen
        // A button is on the same colour as in the layout, as it can be seen through it.
        val ground = layout.look.ground?.takeIf { Look.isColor(it) && screen == null }
        behind.setColor(ground ?: context.getColor(R.color.raised))
        if (screen != null) {
            val scale = SHARE * min(w / screen.width, h / screen.height)
            frame = Box((w - screen.width * scale) / 2, (h - screen.height * scale) / 2, (w + screen.width * scale) / 2, (h + screen.height * scale) / 2)
            others = emptyList()
            pad.hasGround = true
            pad.profile = layout
            size(frame)
        } else {
            val shapes = which.groupBy { shapeOf(it) }.values.sortedByDescending { it.size }.map { it.first() }
            val shown = shapes.firstOrNull() ?: return
            fun large(item: Item) = item.copy(place = placed(item.place, w, h), look = if (which.size == 1) item.look else item.look.copy(letterColor = Look.NONE))
            val alone = layout.copy(id = "picture", preset = Preset.EMPTY, items = shapes.take(1 + MOST_OTHERS).map(::large), starts = emptyList(), look = layout.look.copy(ground = ground))
            val controls = alone.layout(0f, 0f, w, h).controls
            frame = frameOf(controls.first())
            others = if (picture?.fit == Fit.FILL) controls.drop(1) else emptyList() // Otherwise, each has its own place for the picture.
            pad.hasGround = false
            pad.profile = alone.copy(items = listOf(large(shown)))
            size(Box(0f, 0f, w, h))
        }
        invalidate()
    }

    private fun frameOf(c: Control) = if (isAround) c.box() else c.inside()

    private fun size(box: Box) {
        pad.translationX = box.left
        pad.translationY = box.top
        val params = pad.layoutParams as LayoutParams
        if (params.width == box.width.toInt() && params.height == box.height.toInt()) return
        params.width = box.width.toInt()
        params.height = box.height.toInt()
        post { pad.requestLayout() } // Android ignores it while it's still laying out.
    }

    private fun shapeOf(item: Item) = listOf(item.place.round, item.place.corners, isCross(item), (item.place.halfWidth / item.place.halfHeight * 5).toInt())

    private fun isCross(item: Item) = (item.steering ?: if (item.action == Action.DirectionPad) Steering.CROSS else null) == Steering.CROSS

    /** In the middle, as large as there's room with some of the picture around it. */
    private fun placed(old: Place, w: Float, h: Float): Place {
        val unit = Profile.unit(w, h)
        val scale = ROOM * min(w / 2 / old.halfWidth, h / 2 / old.halfHeight) / unit
        return old.copy(anchor = Anchor.CENTER, x = 0f, y = Profile.HEIGHT - h / unit / 2, halfWidth = old.halfWidth * scale, halfHeight = old.halfHeight * scale)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        arrange()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pictures.listen(onPicture)
    }

    override fun onDetachedFromWindow() {
        pictures.forget(onPicture)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val now = picture ?: return
        val found = pictures.find(now.id) ?: return
        now.on(frame, found.width, found.height).let { all.set(it.left, it.top, it.right, it.bottom) }
        canvas.drawBitmap(found.bitmap, null, all, dim)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (screen != null) return canvas.drawRect(frame.left, frame.top, frame.right, frame.bottom, line)
        for (c in others) {
            val box = frameOf(c)
            val small = min(c.halfWidth, c.halfHeight)
            if (c.usedAs == Steering.CROSS) {
                val half = c.halfWidth * 0.33f
                cross.rewind()
                cross.addRect(box.left, c.cy - half, box.right, c.cy + half, Path.Direction.CW)
                upright.rewind()
                upright.addRect(c.cx - half, box.top, c.cx + half, box.bottom, Path.Direction.CW)
                cross.op(upright, Path.Op.UNION)
                canvas.drawPath(cross, line)
            } else if (c.round) canvas.drawOval(box.left, box.top, box.right, box.bottom, line)
            else (if (c.corners == Corners.FULL) small else small * 0.35f).let { canvas.drawRoundRect(box.left, box.top, box.right, box.bottom, it, it, line) }
        }
    }

    private fun change(what: (Picture, width: Float, height: Float) -> Picture) {
        val now = picture ?: return
        val found = pictures.find(now.id) ?: return
        val new = what(now, found.width, found.height)
        if (new == now) return
        picture = new
        onChange(new, false)
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility") // There's nothing to click. The slider next to it also works without touch.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        val isOver = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (isOver) {
            fingers = 0
            picture?.let { onChange(it, true) }
            return true
        }
        val gone = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        val down = (0 until event.pointerCount).filter { it != gone }
        val x = down.map(event::getX).average().toFloat()
        val y = down.map(event::getY).average().toFloat()
        // The middle jumps when a finger comes or goes.
        if (fingers == down.size && (abs(x - lastX) > 0 || abs(y - lastY) > 0)) change { now, width, height -> now.moved(x - lastX, y - lastY, frame, width, height) }
        fingers = down.size
        lastX = x
        lastY = y
        return true
    }

    private companion object {
        /** How much of the room the screen gets, and how much a button. */
        const val SHARE = 0.82f
        const val ROOM = 0.68f

        /** More lines would hide the picture. */
        const val MOST_OTHERS = 3
    }
}
