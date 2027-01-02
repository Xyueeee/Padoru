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
    internal const val VERSION = 2
    private const val FARTHEST = 1000.0 // In layout units, so far more than any screen has.

    /** Of what the user typed for a button. */
    const val LONGEST_TEXT = 4
    private val colors = mapOf(Look.NONE to "NONE", Look.PICTURE to "PICTURE", Look.XBOX to "XBOX", Look.PLAYSTATION to "PLAYSTATION", Look.NINTENDO to "NINTENDO")

    /** What files call them. These never change, or saved profiles wouldn't open any more. */
    private val actions: Map<String, Action> = Button.entries.associate { it.name to Action.Press(it) } + mapOf(
        "LT" to Action.Trigger(left = true),
        "RT" to Action.Trigger(left = false),
        "LEFT_STICK" to Action.Stick(left = true),
        "RIGHT_STICK" to Action.Stick(left = false),
        "DPAD" to Action.DirectionPad,
    ) + Action.ARROWS.associateBy { it.to.name } + (1..ExtraKey.MOST).associate { "EXTRA_$it" to Action.Extra(it) } + ("TURBO" to Action.Turbo)
    private val names = actions.entries.associate { it.value to it.key }

    fun nameOf(action: Action) = names.getValue(action)

    fun actionOf(name: String) = actions[name]

    /** An id is also the name of a folder, so it must never lead to another one. */
    fun isId(id: String): Boolean = Regex("[0-9a-z]{1,32}").matches(id)

    /** As old as it can be, so that an older app still opens everything that it knows. */
    internal fun versionOf(profile: Profile) = if (profile.look != Look.USUAL || profile.items.any { it.look != Look() || it.place.corners != Corners.FULL || it.place.isOval } || profile.lightsStyle > LightsStyle.UPRIGHT || profile.starts.any { !it.isOn }) 2 else 1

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
                .put("groups", JSONArray(item.groups))
                .apply {
                    item.steering?.let { put("steering", it.name) }
                    item.full?.let { put("full", it.name) }
                    item.press?.let { put("press", it.name) }
                    item.end?.let { put("end", it.name) }
                    if (item.turbo != item.action.usualTurbo) put("turbo", item.turbo ?: JSONObject.NULL) // Null is the default, and not there is the usual.
                    if (!item.feelsTurbo) put("feelsTurbo", false)
                    if (!item.alwaysTurbo) put("alwaysTurbo", false)
                    if (item.place.corners != Corners.FULL) put("corners", item.place.corners.name)
                    if (item.look != Look()) put("look", write(item.look))
                },
        )
        return JSONObject()
            .put("version", versionOf(profile))
            .put("id", profile.id)
            .put("name", profile.name)
            .put("preset", profile.preset.name)
            .put("items", items)
            .put("lightsStyle", profile.lightsStyle.name)
            .put("rumble", profile.rumble.style.name)
            .put("rumbleStrength", profile.rumble.strength.name)
            .put("extras", JSONObject().apply { for ((number, key) in profile.extras) put(number.toString(), JSONObject().put("name", key.name)) })
            .put("starts", JSONArray(profile.starts.map { JSONObject().put("by", JSONArray(it.by.map(::nameOf))).put("macro", it.macro).put("run", it.run.name).apply { if (!it.isOn) put("isOn", false); if (it.isTogether) put("isTogether", true) } }))
            .put("turbo", profile.turbo)
            .put("snaps", profile.snaps)
            .put("blinks", profile.blinks)
            .put("press", profile.press.name)
            .put("groupNames", JSONObject().apply { for ((group, name) in profile.groupNames) put(group.toString(), name) })
            .apply { profile.lights?.let { put("lights", JSONObject().put("anchor", it.anchor.name).put("x", it.x.toDouble()).put("y", it.y.toDouble())) } }
            .apply { if (!profile.showsPlayer) put("showsPlayer", false) }
            .apply { if (profile.look != Look.USUAL) put("look", write(profile.look)) }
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
                List(items.length().also { require(it <= Editor.MOST) }) { item(items.getJSONObject(it)) },
                from.optJSONObject("lights")?.let { Spot(Anchor.valueOf(it.getString("anchor")), number(it, "x", -FARTHEST), number(it, "y", -FARTHEST)) },
                LightsStyle.valueOf(from.optString("lightsStyle", LightsStyle.ICONS.name)),
                from.optJSONObject("groupNames")?.let { names -> names.keys().asSequence().associate { it.toInt() to cleanName(names.getString(it), "Group") } }.orEmpty(),
                Rumble(RumbleStyle.valueOf(from.optString("rumble", RumbleStyle.FOLLOW.name)), (strength(from, "rumbleStrength") ?: Strength.MEDIUM).also { require(it != Strength.OFF) }),
                from.optJSONObject("extras")?.let { keys -> keys.keys().asSequence().associate { it.toInt() to extra(it.toInt(), keys.getJSONObject(it)) } }.orEmpty(),
                turbo(from) ?: Turbo.USUAL_RATE,
                !from.has("snaps") || from.getBoolean("snaps"),
                !from.has("blinks") || from.getBoolean("blinks"),
                strength(from, "press") ?: Strength.MEDIUM,
                from.optJSONArray("starts")?.let { all -> List(all.length()) { start(all.getJSONObject(it)) } }.orEmpty().distinctBy { it.by },
                look(from).let { it.copy(design = it.design ?: Look.USUAL.design, letters = it.letters ?: Look.USUAL.letters) },
                !from.has("showsPlayer") || from.getBoolean("showsPlayer"),
            ).withGroupNames().withExtras()
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun number(from: JSONObject, name: String, smallest: Double): Float = from.getDouble(name).also { require(it in smallest..FARTHEST) }.toFloat()

    private fun strength(from: JSONObject, name: String) = from.optString(name, "").takeIf { it.isNotEmpty() }?.let(Strength::valueOf)

    private fun item(from: JSONObject): Item {
        val action = requireNotNull(actions[from.getString("action")])
        return Item(
            action,
            Place(
                Anchor.valueOf(from.getString("anchor")),
                number(from, "x", -FARTHEST),
                number(from, "y", -FARTHEST),
                number(from, "halfWidth", 0.1),
                number(from, "halfHeight", 0.1),
                from.getBoolean("round"),
                Corners.valueOf(from.optString("corners", Corners.FULL.name)),
            ),
            from.optString("steering", "").takeIf { it.isNotEmpty() }?.let(Steering::valueOf),
            from.optJSONArray("groups")?.let { groups -> List(groups.length()) { groups.getInt(it) } }?.also { require(it.size <= Editor.MOST && it.all { id -> id > 0 } && it.distinct() == it) } ?: Presets.groupsOf(action),
            from.optString("full", "").takeIf { it.isNotEmpty() }?.let(Edge::valueOf),
            strength(from, "press"),
            strength(from, "end"),
            if (!action.canRepeat) null else if (!from.has("turbo")) action.usualTurbo else if (from.isNull("turbo")) null else turbo(from),
            !from.has("feelsTurbo") || from.getBoolean("feelsTurbo"),
            !from.has("alwaysTurbo") || from.getBoolean("alwaysTurbo"),
            look(from),
        )
    }

    private fun write(look: Look) = JSONObject().apply {
        look.design?.let { put("design", it.name) }
        look.letters?.let { put("letters", it.name) }
        fun color(name: String, value: Int?, seen: Map<Tone, Int>) {
            if (value != null) put(name, colors[value] ?: value)
            if (seen.isNotEmpty()) put(name + "Opacity", JSONObject().apply { for ((tone, opacity) in seen) put(tone.name, opacity) })
        }
        color("fill", look.fill, look.fillSeen)
        color("outline", look.outline, look.outlineSeen)
        color("letterColor", look.letterColor, look.letterSeen)
        color("pressed", look.pressed, emptyMap())
        color("base", look.base, look.baseSeen)
        color("background", look.ground, look.groundSeen)
        look.text?.let { put("text", it) }
        look.font?.let { font -> put("font", JSONObject().put("name", font.name).apply { font.file?.let { put("file", it) } }) }
        look.letterSize?.let { put("letterSize", it) }
        look.picture?.let { put("picture", write(it)) }
        look.basePicture?.let { put("basePicture", write(it)) }
        look.groundPicture?.let { put("backgroundPicture", write(it)) }
    }

    /** @param all A layout or a button. */
    private fun look(all: JSONObject): Look {
        val from = all.optJSONObject("look") ?: return Look()
        return Look(
            from.optString("design", "").takeIf { it.isNotEmpty() }?.let(Design::valueOf),
            from.optString("letters", "").takeIf { it.isNotEmpty() }?.let(Letters::valueOf),
            color(from, "fill"),
            color(from, "outline")?.also { require(it != Look.PICTURE) },
            color(from, "letterColor")?.also { require(it != Look.PICTURE) },
            seen(from, "fillOpacity"),
            seen(from, "outlineOpacity"),
            seen(from, "letterColorOpacity"),
            from.optString("text", "").let { text -> text.filter { !it.isISOControl() }.trim().take(LONGEST_TEXT) }.ifEmpty { null },
            picture(from, "picture"),
            color(from, "background")?.also { require(Look.isColor(it) || it == Look.PICTURE) },
            picture(from, "backgroundPicture"),
            seen(from, "backgroundOpacity"),
            color(from, "pressed")?.also { require(it != Look.PICTURE) },
            color(from, "base")?.also { require(it !in Look.PRESETS) },
            picture(from, "basePicture"),
            seen(from, "baseOpacity"),
            from.optJSONObject("font")?.let { font -> Font(FontFile.clean(font.getString("name")), if (font.has("file")) font.getString("file").also { require(isId(it)) } else null) },
            if (from.has("letterSize")) from.getInt("letterSize").also { require(it in Look.LETTER_SIZES) } else null,
        )
    }

    private fun write(picture: Picture) =
        JSONObject().put("id", picture.id).put("fit", picture.fit.name).put("zoom", picture.zoom.toDouble()).put("x", picture.x.toDouble()).put("y", picture.y.toDouble()).apply { picture.rest?.let { put("rest", it) } }

    private fun picture(all: JSONObject, name: String): Picture? {
        val from = all.optJSONObject(name) ?: return null
        fun part(name: String) = from.getDouble(name).also { require(it in -1.0..1.0) }.toFloat()
        return Picture(from.getString("id").also { require(isId(it)) }, Fit.valueOf(from.getString("fit")), from.getDouble("zoom").toFloat().also { require(it in Picture.ZOOMS) }, part("x"), part("y"), if (from.has("rest")) from.getInt("rest").also { require(Look.isColor(it)) } else null)
    }

    private fun seen(from: JSONObject, name: String): Map<Tone, Int> =
        from.optJSONObject(name)?.let { all -> all.keys().asSequence().associate { Tone.valueOf(it) to all.getInt(it).also { opacity -> require(opacity in Look.OPACITIES) } } }.orEmpty()

    /** What isn't a colour has a name. */
    private fun color(from: JSONObject, name: String): Int? {
        if (!from.has(name)) return null
        val word = from.get(name) as? String ?: return from.getInt(name).also { require(Look.isColor(it)) }
        return colors.entries.find { it.value == word }.let { requireNotNull(it) }.key
    }

    private fun turbo(from: JSONObject) = if (from.has("turbo")) from.getInt("turbo").also { require(it == Turbo.OFF || it in Turbo.RATES) } else null

    private fun start(from: JSONObject): Start {
        val by = from.getJSONArray("by").let { all -> List(all.length()) { requireNotNull(actionOf(all.getString(it))) } }.toSet()
        require(by.singleOrNull() is Action.Extra || by.size in Start.COMBINED && Action.PRESSED.containsAll(by))
        return Start(by, from.getString("macro").also { require(isId(it)) }, Run.valueOf(from.getString("run")), from.optBoolean("isOn", true), from.optBoolean("isTogether", false))
    }

    private fun extra(number: Int, from: JSONObject) = ExtraKey(cleanName(from.getString("name"), ExtraKey.new(number).name, ExtraKey.LONGEST))
}
