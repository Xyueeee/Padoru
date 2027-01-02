package com.padoru.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The text that a macro is saved as. As with [ProfileFile], older files always open. */
object MacroFile {
    internal const val VERSION = 1

    fun write(macro: Macro): String {
        val blocks = JSONArray()
        for (block in macro.blocks) blocks.put(JSONObject().put("do", nameOf(block)).apply {
            if (block is Block.Controlling) put("control", ProfileFile.nameOf(block.control))
            if (block.ms > 0) put("ms", block.ms)
            // As short as possible, as a recorded stick has thousands.
            if (block is Block.Pressing && block.points.isNotEmpty()) put("points", JSONArray(block.points.map { JSONArray(listOf(it.atMs, short(it.x), short(it.y), it.glides)) }))
        })
        return JSONObject().put("version", VERSION).put("id", macro.id).put("name", macro.name).put("blocks", blocks).toString()
    }

    private fun nameOf(block: Block) = when (block) {
        is Block.Hold -> "HOLD"
        is Block.Press -> "PRESS"
        is Block.Release -> "RELEASE"
        is Block.Wait -> "WAIT"
    }

    /** Far finer than a thumb can be. */
    private fun short(place: Float) = Math.round(place * 1000) / 1000.0

    /** Returns null if it's damaged, from a newer version, or something else. */
    fun read(text: String): Macro? =
        try {
            val from = JSONObject(text)
            require(from.getInt("version") in 1..VERSION)
            val blocks = from.getJSONArray("blocks")
            require(blocks.length() <= Macro.MOST_BLOCKS)
            Macro(from.getString("id").also { require(ProfileFile.isId(it)) }, from.getString("name"), List(blocks.length()) { block(blocks.getJSONObject(it)) })
                .also { require(it.lengthMs <= Macro.LONGEST_MS) }
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun block(from: JSONObject): Block {
        fun control() = requireNotNull(ProfileFile.actionOf(from.getString("control"))).also { require(it in Macro.CONTROLS) }
        fun ms() = from.getInt("ms").also { require(it in 1..Macro.LONGEST_MS) }
        fun points(control: Action): List<Point> {
            val points = from.optJSONArray("points")?.also { require(it.length() <= Macro.MOST_POINTS) }?.let { all -> List(all.length()) { point(all.getJSONArray(it)) } }.orEmpty()
            require(control !is Action.Stick || points.isNotEmpty())
            require(points.isEmpty() || points.first().atMs == 0 && points.zipWithNext().all { (one, next) -> one.atMs <= next.atMs })
            return points
        }
        return when (from.getString("do")) {
            "HOLD" -> control().let { Block.Hold(it, ms(), points(it)) }
            "PRESS" -> control().let { Block.Press(it, points(it)) }
            "RELEASE" -> Block.Release(control())
            "WAIT" -> Block.Wait(ms())
            else -> throw IllegalArgumentException()
        }
    }

    private fun point(from: JSONArray) = Point(from.getInt(0).also { require(it in 0..Macro.LONGEST_MS) }, place(from.getDouble(1)), place(from.getDouble(2)), from.getBoolean(3))

    private fun place(it: Double): Float = it.also { require(it in -1.0..1.0) }.toFloat()
}
