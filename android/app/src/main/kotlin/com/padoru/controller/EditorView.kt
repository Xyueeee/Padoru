package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.FrameLayout
import com.padoru.core.Area
import com.padoru.core.Box
import com.padoru.core.Control
import com.padoru.core.Edge
import com.padoru.core.Editor
import com.padoru.core.Lights
import com.padoru.core.Font
import com.padoru.core.Look
import com.padoru.core.Presets
import com.padoru.core.Profile
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Changes the layout on the controller itself, in full size, on a grid. Touches move and resize. A small bar has what's always
 * needed, and everything else is on [EditorPages].
 */
@SuppressLint("ViewConstructor")
class EditorView(context: Context, private val screen: Screen) : FrameLayout(context), EditorPages.Host {
    interface Screen {
        fun changed(profile: Profile)
        fun save(profile: Profile, name: String)

        /** What was changed isn't wanted. */
        fun leave(profile: Profile)

        /** See [EditorPages.Host.choosePicture]. */
        fun choosePicture(isLarge: Boolean, onStart: () -> Unit, onDone: (String?) -> Unit): Boolean

        /** See [EditorPages.Host.chooseFont]. */
        fun chooseFont(onStart: () -> Unit, onDone: (Font?, Int) -> Unit): Boolean
    }

    private val dp = resources.displayMetrics.density
    private val grid = GridView(context)
    private val pad = PadView(context, Presets.STANDARD).apply { hasGround = false } // The grid is in between.
    private val groundView = GroundView(context)
    private val ground = Ground(context)
    private val pictures = (context.applicationContext as PadoruApp).pictures
    private val onPicture = {
        colorLines()
        if (pages.isAt(EditorPages.Kind.FONT) || pages.isAt(EditorPages.Kind.LETTERS)) pages.update() // Fonts were found.
    }

    /** Where to get the colours of lines from, so that they're seen on what's behind them. */
    private var palette = context
    private val status = StatusView(context).apply {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        say(context.getString(R.string.sample_words))
    }
    private val frame = FrameView(context)
    private val pages = EditorPages(context, this)
    private val bar = ToolBar(context, ::moveBar)
    private val undo = bar.add(R.drawable.ic_undo, R.string.undo) { use { it.undo() } }
    private val redo = bar.add(R.drawable.ic_redo, R.string.redo) { use { it.redo() } }
    private val group = bar.add(R.drawable.ic_select_more, R.string.group_start) { use { if (it.isGrouping) it.finishGroup() else it.startGroup() } }

    private var saved: Profile? = null
    override var isNew = false
        private set

    /** What to start with once the size is known. */
    private var first: ((Editor) -> Unit)? = null
    override var editor: Editor? = null
        private set
    override var area = Area(0f, 0f)
        private set
    private var cameras = emptyList<Rect>()

    /** Where the bar's middle is. Null until it has its first place. */
    private var barAt: Pair<Float, Float>? = null

    /** Whether the user put it there. Otherwise, it makes room by itself when buttons come and go. */
    private var isBarMoved = false
    private var placedFor = 0
    private var told: Profile? = null

    init {
        bar.add(R.drawable.ic_add, R.string.add_title) { stopGroup(); pages.openAdd() }
        bar.add(R.drawable.ic_options, R.string.options) { stopGroup(); pages.openOptions() }
        bar.add(R.drawable.ic_save, R.string.save) { pages.save() }
        bar.add(R.drawable.ic_close, R.string.leave_editor, ::askToLeave)
        for (view in listOf(bar, status)) view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        setBackgroundColor(context.getColor(R.color.background))
        addView(groundView)
        addView(grid)
        addView(pad)
        addView(status, LayoutParams(WRAP, WRAP))
        addView(frame)
        addView(bar, LayoutParams(WRAP, WRAP))
        addView(pages.view)
        // Not only covered, or a screen reader would still find it.
        pages.view.onOpen = { bar.importantForAccessibility = if (it) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO }
        visibility = GONE
    }

    val isOpen get() = saved != null

    /** The one that's being changed. */
    val profile get() = editor?.profile ?: saved

    /**
     * @param saved What undoing everything leads back to.
     * @param draft What was changed before, if anything.
     * @param isNew Whether [saved] isn't one of the user's layouts yet.
     * @param isFirst Whether it was made just now. It starts with everything selected, to fit it to the screen, or with
     *   something to add if there's nothing.
     */
    fun open(saved: Profile, draft: Profile? = null, isNew: Boolean = false, isFirst: Boolean = false) {
        this.saved = saved
        this.isNew = isNew
        told = draft ?: saved
        editor = null
        barAt = null
        isBarMoved = false
        first = {
            if (draft != null) it.replace(draft)
            if (isFirst) if (saved.items.isEmpty()) pages.openAdd() else it.selectAll()
        }
        rebuild()
    }

    /** Goes on where [old] was, with everything that can still be undone. For when the app becomes dark or light. */
    fun take(old: EditorView) {
        saved = old.saved ?: return
        isNew = old.isNew
        told = old.told
        first = old.first
        area = old.area
        grid.area = area
        editor = old.editor
        barAt = old.barAt
        isBarMoved = old.isBarMoved
        placedFor = old.placedFor
        pages.take(old.pages)
    }

    /** Something else changed it. */
    fun refresh() {
        update()
        tell()
    }

    /** Back leaves what's in front, and asks before anything is lost. */
    fun back() {
        if (pages.isOpen) pages.back() else if (editor?.isGrouping == true) stopGroup() else askToLeave()
    }

    private fun askToLeave() {
        if (isNew || profile != saved) pages.openLeave() else leave()
    }

    override fun leave() {
        screen.leave(profile ?: return)
    }

    override fun save(name: String) {
        screen.save(profile ?: return, name)
    }

    fun close() {
        saved = null
        editor = null
        pages.close()
        visibility = GONE
    }

    fun showLights(lights: Lights, player: Int) {
        for (view in listOf(status.lights, pages.view.lights)) view.show(lights, player)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val cutout = insets.displayCutout
        cameras = cutout?.boundingRects.orEmpty()
        val new = Area(area.width, area.height, (cutout?.safeInsetLeft ?: 0).toFloat(), (cutout?.safeInsetRight ?: 0).toFloat())
        if (new != area) {
            area = new
            editor?.let { now -> first = { it.replace(now.profile) } }
            barAt = null
            editor = null
            post(::rebuild)
        }
        return super.onApplyWindowInsets(insets)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        post(::rebuild) // Android ignores new sizes of the bar while it's still laying out.
    }

    private fun rebuild() {
        val saved = saved ?: return
        if (width == 0 || height == 0) return
        val new = Area(width - area.before - area.after, height.toFloat(), area.before, area.after)
        if (new == area && editor != null) return update()
        area = new
        grid.area = new
        if (editor != null) barAt = null
        val before = editor
        val now = Editor(saved, area, { LightsView.sizeOn(width, height, dp, it) }, SMALLEST_DP * dp)
        editor = now
        if (before != null) now.replace(before.profile) else first?.invoke(now)
        update()
        placeName()
    }

    private fun update() {
        val editor = editor ?: return
        pad.profile = editor.profile
        groundView.look = editor.profile.look
        colorLines()
        if (!isBarMoved && editor.controls.size != placedFor) barAt = null
        placedFor = editor.controls.size
        bar.show(undo, isEnabled = editor.canUndo)
        bar.show(redo, isEnabled = editor.canRedo)
        bar.show(group, isOn = editor.isGrouping)
        if (editor.isGrouping) bar.change(group, R.drawable.ic_select_done, R.string.group_done) else bar.change(group, R.drawable.ic_select_more, R.string.group_start)
        pages.update()
        place()
        frame.update()
    }

    private fun colorLines() {
        val look = (profile ?: return).look
        palette = ground.contextAt(look, width.toFloat(), height.toFloat(), Box(0f, 0f, width.toFloat(), height.toFloat()))
        grid.color = palette.getColor(R.color.text) and 0xFFFFFF
        grid.edge = if (look.ground == Look.PICTURE) palette.getColor(R.color.background) and 0xFFFFFF else null
        frame.invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        pictures.listen(onPicture)
    }

    override fun onDetachedFromWindow() {
        pictures.forget(onPicture)
        super.onDetachedFromWindow()
    }

    override fun choosePicture(isLarge: Boolean, onStart: () -> Unit, onDone: (String?) -> Unit) = screen.choosePicture(isLarge, onStart, onDone)

    override fun chooseFont(onStart: () -> Unit, onDone: (Font?, Int) -> Unit) = screen.chooseFont(onStart, onDone)

    private fun stopGroup() {
        editor?.stopGroup()
        update()
    }

    override fun use(what: (Editor) -> Unit) {
        what(editor ?: return)
        update()
        tell()
    }

    override fun slide(what: (Editor) -> Unit) {
        what(editor ?: return)
        update()
    }

    /** The finger is gone, so what it did is one step. */
    private fun settle() {
        editor?.release()
        update()
        tell()
    }

    /** Tells about a change once the finger is gone. */
    private fun tell() {
        placeName()
        val now = editor?.profile ?: return
        if (now == told) return
        told = now
        screen.changed(now)
    }

    private fun placeName() {
        grid.wordsX = editor?.roomBelow(grid.wordsWidth / 2, grid.wordsHeight) ?: return
    }

    private fun place() {
        val editor = editor ?: return
        status.place(editor.profile, area)
        if (bar.width == 0) return
        val halfWidth = bar.width / 2f
        val halfHeight = bar.height / 2f
        val (x, y) = barAt ?: editor.roomFor(halfWidth, halfHeight).let { (x, y) -> x + area.before to y }.also { barAt = it }
        bar.translationX = x.coerceIn(halfWidth, (width - halfWidth).coerceAtLeast(halfWidth)) - halfWidth
        bar.translationY = y.coerceIn(halfHeight, (height - halfHeight).coerceAtLeast(halfHeight)) - halfHeight
    }

    private fun moveBar(dx: Float, dy: Float) {
        // From where it is, or it would stay at the edge until the finger is back.
        barAt = bar.translationX + bar.width / 2f + dx to bar.translationY + bar.height / 2f + dy
        isBarMoved = true
        place()
    }

    private fun px(value: Int) = (value * dp).toInt()

    /** Takes the touches, and draws what's selected, what it snapped to and where the camera is. */
    private inner class FrameView(context: Context) : View(context) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var isMoving = false
        private var isResizing = false

        /** The side that's being moved. */
        private var stretched: Edge? = null

        /** What was selected before the frame that's being drawn now. Null if there's none. */
        private var framed: Set<Int>? = null

        /** Around everything that's selected, as left, top, right and bottom. */
        private fun box(): FloatArray? {
            val editor = editor ?: return null
            val controls = editor.controls
            val all: List<Control> = if (editor.areLightsSelected) listOf(editor.lights) else editor.selected.map { controls[it] }
            if (all.isEmpty()) return null
            return floatArrayOf(
                all.minOf { it.cx - it.halfWidth } + area.before, all.minOf { it.cy - it.halfHeight },
                all.maxOf { it.cx + it.halfWidth } + area.before, all.maxOf { it.cy + it.halfHeight },
            )
        }

        /** Draws again. Only what's dragged from the edge of the screen keeps Android from going back there. */
        fun update() {
            invalidate()
            if (Build.VERSION.SDK_INT < 29) return
            val box = box()
            systemGestureExclusionRects = when {
                box == null -> emptyList()
                editor?.isAllSelected == true -> corners(box).map { (x, y) -> Rect(x.toInt() - px(24), y.toInt() - px(24), x.toInt() + px(24), y.toInt() + px(24)) }
                else -> listOf(Rect(box[0].toInt(), box[1].toInt(), box[2].toInt(), box[3].toInt()))
            }
        }

        private fun corners(box: FloatArray) = listOf(box[0] to box[1], box[2] to box[1], box[2] to box[3], box[0] to box[3])

        private fun sides(box: FloatArray): List<Pair<Edge, Pair<Float, Float>>> {
            val x = (box[0] + box[2]) / 2
            val y = (box[1] + box[3]) / 2
            return listOf(Edge.TOP to (x to box[1]), Edge.RIGHT to (box[2] to y), Edge.BOTTOM to (x to box[3]), Edge.LEFT to (box[0] to y))
        }

        /** The side that a finger there means. Further in it means the button itself, or a small one couldn't be moved. */
        private fun sideAt(box: FloatArray, x: Float, y: Float): Edge? {
            val (edge, at) = sides(box).minBy { (_, at) -> hypot(x - at.first, y - at.second) }
            val inwards = when (edge) {
                Edge.TOP -> y - box[1]
                Edge.BOTTOM -> box[3] - y
                Edge.LEFT -> x - box[0]
                Edge.RIGHT -> box[2] - x
            }
            val depth = (if (edge.isVertical) box[3] - box[1] else box[2] - box[0]) * 0.2f
            val distance = hypot(x - at.first, y - at.second)
            return edge.takeIf { distance <= px(24) && inwards <= min(depth, 14 * dp) && corners(box).all { (cx, cy) -> hypot(x - cx, y - cy) > distance } }
        }

        private fun fromMiddle(box: FloatArray, x: Float, y: Float) = hypot(x - (box[0] + box[2]) / 2, y - (box[1] + box[3]) / 2).coerceAtLeast(1f)

        @SuppressLint("ClickableViewAccessibility") // There's nothing to click, only places to drag to.
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val editor = editor ?: return true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    lastX = event.x
                    lastY = event.y
                    isMoving = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isMoving) {
                        if (hypot(event.x - startX, event.y - startY) < slop) return true
                        begin(editor)
                    }
                    val box = box()
                    val also = framed
                    val side = stretched
                    if (side != null) editor.stretch(side, when (side) {
                        Edge.TOP -> startY - event.y
                        Edge.BOTTOM -> event.y - startY
                        Edge.LEFT -> startX - event.x
                        Edge.RIGHT -> event.x - startX
                    })
                    else if (also != null) editor.selectIn(startX - area.before, startY, event.x - area.before, event.y, also)
                    else if (box != null) {
                        if (isResizing) editor.resize(fromMiddle(box, event.x, event.y) / fromMiddle(box, lastX, lastY))
                        else editor.drag(event.x - lastX, event.y - lastY)
                    }
                    lastX = event.x
                    lastY = event.y
                    this@EditorView.update()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isMoving && event.actionMasked == MotionEvent.ACTION_UP) editor.tap(startX - area.before, startY)
                    isMoving = false
                    framed = null
                    stretched = null
                    bar.animate().alpha(1f).setDuration(FADE_MS)
                    settle()
                }
            }
            return true
        }

        /** What's dragged is what the finger came down on, whether it was selected before or not. */
        private fun begin(editor: Editor) {
            isMoving = true
            val box = box()
            stretched = if (box != null && editor.canStretch) sideAt(box, startX, startY) else null
            isResizing = stretched == null && box != null && !editor.areLightsSelected && corners(box).any { (x, y) -> hypot(startX - x, startY - y) <= px(24) }
            val x = startX - area.before
            // While grouping, only what's selected already is moved. Everywhere else, a frame starts.
            val isHeld = stretched != null || isResizing || if (editor.isGrouping) editor.holds(x, startY) else editor.grab(x, startY)
            framed = if (isHeld) null else if (editor.isGrouping) editor.selected else emptySet()
            bar.animate().alpha(0f).setDuration(FADE_MS) // It may be where this is going.
        }

        override fun onDraw(canvas: Canvas) {
            val editor = editor ?: return
            // A picture can be as bright as they are in some places.
            if (editor.profile.look.ground == Look.PICTURE) line.setShadowLayer(1.5f * dp, 0f, 0f, palette.getColor(R.color.background)) else line.clearShadowLayer()
            line.color = palette.getColor(R.color.ring)
            for (camera in cameras) canvas.drawRoundRect(camera.left.toFloat(), camera.top.toFloat(), camera.right.toFloat(), camera.bottom.toFloat(), 6 * dp, 6 * dp, line)
            line.color = palette.getColor(R.color.soft)
            editor.guideX?.let { canvas.drawLine(it + area.before, 0f, it + area.before, height.toFloat(), line) }
            editor.guideY?.let { canvas.drawLine(0f, it, width.toFloat(), it, line) }
            if (framed != null) canvas.drawRect(min(startX, lastX), min(startY, lastY), max(startX, lastX), max(startY, lastY), line)
            val box = box() ?: return
            line.color = palette.getColor(R.color.text)
            // Each on its own too, as the frame around them can have others in it.
            if (editor.isGrouping || editor.selected.size > 1 && !editor.isOneGroup && !editor.isAllSelected) editor.controls.let { all ->
                for (i in editor.selected) all[i].let { canvas.drawRoundRect(it.cx + area.before - it.halfWidth - 3 * dp, it.cy - it.halfHeight - 3 * dp, it.cx + area.before + it.halfWidth + 3 * dp, it.cy + it.halfHeight + 3 * dp, 6 * dp, 6 * dp, line) }
            }
            if (editor.isGrouping || framed != null) return
            canvas.drawRect(box[0], box[1], box[2], box[3], line)
            if (editor.areLightsSelected) return // They're always the same size.
            fill.color = line.color
            for ((x, y) in corners(box)) canvas.drawCircle(x, y, 5 * dp, fill)
            if (editor.canStretch) for ((edge, at) in sides(box)) {
                val along = 8 * dp
                val across = 2.5f * dp
                val (x, y) = at
                if (edge.isVertical) canvas.drawRoundRect(x - along, y - across, x + along, y + across, across, across, fill)
                else canvas.drawRoundRect(x - across, y - along, x + across, y + along, across, across, fill)
            }
        }
    }

    private companion object {
        const val WRAP = LayoutParams.WRAP_CONTENT
        const val SMALLEST_DP = 18f
        const val FADE_MS = 100L
    }
}
