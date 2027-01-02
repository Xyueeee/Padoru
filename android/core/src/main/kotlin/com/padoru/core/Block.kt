package com.padoru.core

/** What a [Macro] is put together from. They run one after the other. */
sealed interface Block {
    /** How long it takes until the next one. */
    val ms: Int get() = 0

    /** Presses it, waits and releases it. */
    data class Hold(override val control: Action, override val ms: Int, override val points: List<Point> = emptyList()) : Pressing

    /** Presses it until its [Release], while the next blocks go on. */
    data class Press(override val control: Action, override val points: List<Point> = emptyList()) : Pressing

    data class Release(override val control: Action) : Controlling

    data class Wait(override val ms: Int) : Block

    /** @property control One of [Macro.CONTROLS]. */
    sealed interface Controlling : Block {
        val control: Action
    }

    /** @property points See [Step.points]. */
    sealed interface Pressing : Controlling {
        val points: List<Point>
    }
}

/** A step, and which block it starts and which one it ends with. Both are the same for [Block.Hold]. */
data class Placed(val step: Step, val from: Int, val to: Int)

/** When each block is, and how long all of them take. */
internal class Course(blocks: List<Block>) {
    val placed: List<Placed>
    val startsMs: List<Int>
    val lengthMs: Int

    init {
        val all = mutableListOf<Placed>()
        val pressed = LinkedHashMap<Action, Pair<Int, Int>>()
        val starts = mutableListOf<Int>()
        var now = 0
        fun place(block: Block.Pressing, from: Int, startMs: Int, to: Int, endMs: Int) {
            val length = endMs - startMs
            if (length > 0) all += Placed(Step(block.control, startMs, length, block.points.filter { it.atMs < length }), from, to)
        }
        fun release(control: Action, to: Int) {
            val (from, startMs) = pressed.remove(control) ?: return
            place(blocks[from] as Block.Press, from, startMs, to, now)
        }
        for ((i, block) in blocks.withIndex()) {
            starts += now
            when (block) {
                is Block.Press -> {
                    release(block.control, i)
                    pressed[block.control] = i to now
                }
                is Block.Release -> release(block.control, i)
                is Block.Hold -> place(block, i, now, i, now + block.ms)
                is Block.Wait -> Unit
            }
            now += block.ms
        }
        for (left in pressed.keys.toList()) release(left, blocks.lastIndex)
        val starting = all.map { it.step.control to it.step.startMs }.toSet()
        placed = all.map { if (it.step.control !is Action.Stick && it.step.control to it.step.endMs in starting) it.copy(step = endedEarly(it.step)) else it }
            .sortedWith(compareBy({ it.step.startMs }, { it.from }))
        startsMs = starts
        lengthMs = now
    }

    /** For when it's pressed again right after, or a game would see one long press. */
    private fun endedEarly(step: Step): Step {
        val length = step.lengthMs - minOf(GAP_MS, step.lengthMs / 2)
        return step.copy(lengthMs = length, points = step.points.filter { it.atMs < length })
    }

    private companion object {
        const val GAP_MS = 33 // Games look about 60 times a second.
    }
}

/** The fewest blocks that do the same. */
fun blocksOf(steps: List<Step>): List<Block> {
    val sorted = steps.sortedBy { it.startMs }
    val blocks = mutableListOf<Block>()
    val pressed = mutableListOf<Step>()
    var now = 0
    fun waitUntil(ms: Int) {
        if (ms > now) blocks += Block.Wait(ms - now)
        now = maxOf(now, ms)
    }
    fun releaseUntil(ms: Int) {
        for (step in pressed.filter { it.endMs <= ms }.sortedBy { it.endMs }) {
            waitUntil(step.endMs)
            blocks += Block.Release(step.control)
            pressed -= step
        }
    }
    for ((i, step) in sorted.withIndex()) {
        releaseUntil(step.startMs)
        waitUntil(step.startMs)
        val isAlone = pressed.none { it.endMs < step.endMs } && sorted.getOrNull(i + 1).let { it == null || it.startMs >= step.endMs }
        if (isAlone) {
            blocks += Block.Hold(step.control, step.lengthMs, step.points)
            now = step.endMs
        } else {
            blocks += Block.Press(step.control, step.points)
            pressed += step
        }
    }
    releaseUntil(Int.MAX_VALUE)
    return blocks
}
