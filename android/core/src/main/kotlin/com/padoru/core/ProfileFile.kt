package com.padoru.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The text that a profile is saved as. Older files always open, so everything added later needs a default here.
 *
 * Android's own JSON classes are older than the ones that the tests use. They have no put for a Float, for example.
 */
object ProfileFile {
    private const val VERSION = 1
    private const val FARTHEST = 1000.0 // In layout units, so far more than any screen has.

    /** What files call them. These never change, or saved profiles wouldn't open any more. */
    private val actions: Map<String, Action> = Button.entries.associate { it.name to Action.Press(it) } + mapOf(
        "LT" to Action.Trigger(left = true),
        "RT" to Action.Trigger(left = false),
        "LEFT_STICK" to Action.Stick(left = true),
        "RIGHT_STICK" to Action.Stick(left = false),
        "DPAD" to Action.DirectionPad,
    )
    private val names = actions.entries.associate { it.value to it.key }

    /** An id is also the name of a folder, so it must never lead to another one. */
    fun isId(id: String): Boolean = Regex("[0-9a-z]{1,32}").matches(id)

    fun write(profile: Profile): String {
        val items = JSONArray()
        for (item in profile.items) items.put(
            JSONObject()
                .put("action", names.getValue(item.action))
                .put("anchor", item.place.anchor.name)
                .put("x", item.place.x.toDouble())
                .put("y", item.place.y.toDouble())
                .put("halfWidth", item.place.halfWidth.toDouble())
                .put("halfHeight", item.place.halfHeight.toDouble())
                .put("round", item.place.round)
                .put("hidden", item.isHidden),
        )
        return JSONObject()
            .put("version", VERSION)
            .put("id", profile.id)
            .put("name", profile.name)
            .put("preset", profile.preset.name)
            .put("items", items)
            .toString()
    }

    /** Returns null if it's damaged, from a newer version, or something else. */
    fun read(text: String): Profile? =
        try {
            val from = JSONObject(text)
            require(from.getInt("version") in 1..VERSION)
            val items = from.getJSONArray("items")
            Profile(
                from.getString("id").also { require(isId(it)) },
                from.getString("name"),
                Preset.valueOf(from.getString("preset")),
                List(items.length()) { item(items.getJSONObject(it)) }.also { all -> require(all.distinctBy { it.action }.size == all.size) },
            )
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun item(from: JSONObject): Item {
        fun number(name: String, smallest: Double): Float = from.getDouble(name).also { require(it in smallest..FARTHEST) }.toFloat()
        return Item(
            requireNotNull(actions[from.getString("action")]),
            Place(
                Anchor.valueOf(from.getString("anchor")),
                number("x", -FARTHEST),
                number("y", -FARTHEST),
                number("halfWidth", 0.1),
                number("halfHeight", 0.1),
                from.getBoolean("round"),
            ),
            from.optBoolean("hidden", false),
        )
    }
}
