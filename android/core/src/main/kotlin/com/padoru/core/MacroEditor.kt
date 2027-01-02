package com.padoru.core

/** Changes a macro by hand, one block at a time. */
class MacroEditor(start: Macro) {
    var macro = start
        private set

    /** Which of the blocks, and which of its points. New blocks go after it, or to the end if there's none. */
    var selected: Int? = null
        private set
    var pointAt = 0

    private val undos = ArrayDeque<List<Block>>()
    private var isDragging = false
    val canUndo get() = undos.isNotEmpty()

    /** How many more blocks there can be, and how much more time. */
    val room get() = Macro.MOST_BLOCKS - macro.blocks.size
    val roomMs get() = Macro.LONGEST_MS - macro.lengthMs

    /** Why nothing can be added. */
    enum class Limit { BLOCKS, TIME }

    val limit get() = if (room <= 0) Limit.BLOCKS else if (roomMs < USUAL_MS) Limit.TIME else null
    val canDuplicate get() = limit == null && block.let { it != null && it.ms <= roomMs }
    val block get() = selected?.let(macro.blocks::getOrNull)

    /** How long the selected one presses its button. */
    val lengthMs get() = macro.placed.find { it.from == selected }?.step?.lengthMs ?: 0

    /** What's still pressed after the selected block, or at the end. */
    val heldHere: Set<Action> get() {
        val held = mutableSetOf<Action>()
        for (block in macro.blocks.take((selected ?: macro.blocks.lastIndex) + 1)) when (block) {
            is Block.Press -> held += block.control
            is Block.Release -> held -= block.control
            else -> Unit
        }
        return held
    }

    /** Why a block doesn't do what it looks like. */
    enum class Problem { NEVER_RELEASED, NEVER_PRESSED, NO_TIME }

    val problem get() = selected?.let(::problemOf)

    fun problemOf(index: Int): Problem? = when (val block = macro.blocks[index]) {
        is Block.Press -> when {
            macro.placed.none { it.from == index } -> Problem.NO_TIME
            macro.blocks.drop(index + 1).none { it is Block.Release && it.control == block.control } -> Problem.NEVER_RELEASED
            else -> null
        }
        is Block.Release -> {
            val before = macro.blocks.take(index).findLast { it is Block.Press && it.control == block.control || it is Block.Release && it.control == block.control }
            if (before is Block.Press) null else Problem.NEVER_PRESSED
        }
        else -> null
    }

    /** Where the selected stick or trigger goes, also if it's only pulled all the way. */
    val points: List<Point> get() = (block as? Block.Pressing)?.let { it.points.ifEmpty { if (it.control is Action.Trigger) listOf(Point(0, 1f)) else emptyList() } }.orEmpty()
    val point get() = points.getOrNull(pointAt)
    val canAddPoint get() = points.size in 1 until Macro.MOST_POINTS && points.last().atMs < lengthMs - 1

    fun select(index: Int?) {
        selected = index
        pointAt = 0
    }

    fun undo() {
        macro = macro.copy(blocks = undos.removeLastOrNull() ?: return)
        isDragging = false
        select(null)
    }

    /** What's dragged is one step for [undo] until then. */
    fun release() {
        isDragging = false
    }

    /** All of them, by what was just recorded. */
    fun replace(blocks: List<Block>) {
        select(null)
        keep(blocks)
    }

    fun rename(name: String) {
        macro = macro.copy(name = cleanName(name, macro.name))
    }

    fun add(block: Block) = add(listOf(block))

    /** All or none of them, and the first one is selected. */
    fun add(blocks: List<Block>) {
        if (blocks.isEmpty() || blocks.size > room || blocks.sumOf { it.ms } > roomMs) return
        val at = (selected ?: macro.blocks.lastIndex) + 1
        keep(macro.blocks.take(at) + blocks + macro.blocks.drop(at))
        select(at)
    }

    fun duplicate() = block?.let(::add)

    fun remove() {
        val own = selected ?: return
        keep(macro.blocks.filterIndexed { i, _ -> i != own })
        select(null)
    }

    /** @param by -1 is up, towards the start. */
    fun canMove(by: Int) = selected?.let { it + by in macro.blocks.indices } == true

    fun move(by: Int) {
        val own = selected ?: return
        if (!canMove(by)) return
        keep(macro.blocks.toMutableList().apply { add(own + by, removeAt(own)) })
        selected = own + by
    }

    fun use(control: Action) = change {
        val points = ((it as? Block.Pressing)?.takeIf { it.control::class == control::class }?.points) ?: usualPoints(control)
        when (it) {
            is Block.Hold -> it.copy(control = control, points = points)
            is Block.Press -> it.copy(control = control, points = points)
            is Block.Release -> it.copy(control = control)
            is Block.Wait -> it
        }
    }

    fun lasts(ms: Int) {
        change {
            val most = roomMs + it.ms
            when (it) {
                is Block.Hold -> ms.coerceIn(SHORTEST_MS, maxOf(SHORTEST_MS, most)).let { length -> it.copy(ms = length, points = it.points.filter { point -> point.atMs < length }) }
                is Block.Wait -> it.copy(ms = ms.coerceIn(SHORTEST_WAIT_MS, maxOf(SHORTEST_WAIT_MS, most)))
                else -> it
            }
        }
        pointAt = pointAt.coerceIn(0, points.lastIndex.coerceAtLeast(0))
    }

    fun addPoint() {
        val last = points.lastOrNull() ?: return
        if (!canAddPoint) return
        pointAt = points.size
        points(points + last.copy(atMs = (last.atMs + USUAL_MS).coerceAtMost(lengthMs - 1)))
    }

    /** Changes the one at [pointAt]. The first one is always at the start. */
    fun point(new: Point, isDragged: Boolean = false) {
        val block = block as? Block.Pressing ?: return
        if (pointAt !in points.indices) return
        val isTrigger = block.control is Action.Trigger
        val clean = Point(
            if (pointAt == 0) 0 else new.atMs.coerceIn(0, (lengthMs - 1).coerceAtLeast(0)),
            new.x.coerceIn(if (isTrigger) 0f else -1f, 1f),
            if (isTrigger) 0f else new.y.coerceIn(-1f, 1f),
            new.glides && pointAt > 0,
        )
        val all = points.mapIndexed { i, it -> if (i == pointAt) clean else it }
        val sorted = all.take(1) + all.drop(1).sortedBy { it.atMs }
        pointAt = sorted.indexOfFirst { it === clean }
        points(sorted, isDragged)
    }

    fun removePoint() {
        if (pointAt !in 1..points.lastIndex) return
        val left = points.filterIndexed { i, _ -> i != pointAt }
        pointAt--
        points(left)
    }

    private fun points(new: List<Point>, isDragged: Boolean = false) = change(isDragged) {
        when (it) {
            is Block.Hold -> it.copy(points = new)
            is Block.Press -> it.copy(points = new)
            else -> it
        }
    }

    private fun change(isDragged: Boolean = false, how: (Block) -> Block) {
        val own = selected ?: return
        keep(macro.blocks.mapIndexed { i, it -> if (i == own) how(it) else it }, isDragged)
    }

    private fun keep(blocks: List<Block>, isDragged: Boolean = false) {
        if (blocks == macro.blocks) return
        if (!isDragged || !isDragging) undos.addLast(macro.blocks)
        if (undos.size > UNDOS) undos.removeFirst()
        isDragging = isDragged
        macro = macro.copy(blocks = blocks)
    }

    companion object {
        private const val USUAL_MS = 100
        private const val SHORTEST_MS = 33 // Games look about 60 times a second, and a lost Wi-Fi message is repeated after 20 ms.
        private const val SHORTEST_WAIT_MS = 10
        private const val UNDOS = 100

        // What a new one is like.
        fun hold(control: Action) = Block.Hold(control, USUAL_MS, usualPoints(control))
        fun press(control: Action) = Block.Press(control, usualPoints(control))
        fun wait() = Block.Wait(USUAL_MS)

        private fun usualPoints(control: Action) = if (control is Action.Stick) listOf(Point(0, 0f, -1f)) else emptyList()
    }
}
