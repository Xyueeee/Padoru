package com.padoru.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class Anchor { LEFT, CENTER, RIGHT }

/**
 * Where a control is, in layout units. [x] is from the anchor: from the left edge, from the right edge, or right of the
 * middle. [y] is from the top of the design, which is [Profile.HEIGHT] high and sits at the bottom of the screen.
 */
data class Place(val anchor: Anchor, val x: Float, val y: Float, val halfWidth: Float, val halfHeight: Float = halfWidth, val round: Boolean = true, val corners: Corners = Corners.FULL) {
    val shape get() = Shape.of(round, corners, halfWidth, halfHeight)

    /** A circle that was stretched. */
    val isOval get() = round && abs(halfWidth - halfHeight) > 0.02f * max(halfWidth, halfHeight)
}

/** Where the middle of the lights is, as in [Place]. */
data class Spot(val anchor: Anchor, val x: Float, val y: Float)

/**
 * How the lights look.
 *
 * @property width What they take up, in layout units. The words below are as wide, so a dot has more room than it needs.
 */
enum class LightsStyle(val width: Float, val height: Float) {
    /** One for each kind of connection. */
    ICONS(56f, 10f),

    /** Only those that are in use, connecting or need the user. */
    USED(44f, 10f),

    /** As [ICONS], but only small dots. */
    DOTS(38f, 7f),

    /** Was planned for v1.5 and is in its files, but looks like [ICONS]. */
    UPRIGHT(56f, 10f),

    /** One for everything, see [Signal]. */
    DOT(38f, 7f),

    /** The same with a word. */
    LABEL(46f, 9f);

    /** At first, they're as far down as LB and RB. */
    val top get() = 12f - height / 2
}

/** Half of what the lights take up in pixels, always with room for the words. [top] is how far below the upper edge they are at first. */
data class LightsSize(val halfWidth: Float, val halfHeight: Float, val top: Float = 0f)

/**
 * What a controller is drawn on, in pixels. [before] and [after] are the sides next to the camera, which only controls that
 * the user put there use.
 */
data class Area(val width: Float, val height: Float, val before: Float = 0f, val after: Float = 0f)

/** How a stick or the D-pad is used. */
enum class Steering {
    /** Moved like a joystick, from where the thumb lands. */
    STICK,

    /** Pressed like a D-pad, in 8 directions. */
    CROSS,
}

/** An edge of a control, whatever its shape. */
enum class Edge {
    TOP, BOTTOM, LEFT, RIGHT;

    val isVertical get() = this == TOP || this == BOTTOM

    /** The one for the other direction. Up goes with right, and down with left. */
    val turned get() = when (this) {
        TOP -> RIGHT
        RIGHT -> TOP
        BOTTOM -> LEFT
        LEFT -> BOTTOM
    }
}

/**
 * One control. The same [action] can be there more than once.
 *
 * @property steering Only for sticks and the D-pad. Null for what each is by itself. What the game gets stays the same.
 * @property groups Those that share a number are moved and resized together in the editor. A group can be in a larger one, so
 *   these are all that it's in, from the inside out.
 * @property full Only for triggers. Where a linear one is 1, with 0 at the opposite edge. Null for a tactile one, which is 1 everywhere.
 * @property press How a press feels. Null if it's as the layout says.
 * @property end The same for when a linear trigger gets to 1.
 * @property turbo How often a second it's pressed while it's held, as one of [Turbo.RATES], or [Turbo.OFF]. Null if it's as the
 *   layout says. Only for what [Action.canRepeat].
 * @property feelsTurbo Whether each of those presses is felt like [press], not only the finger.
 * @property alwaysTurbo Whether its own [turbo] also works while the turbo button is off. The layout's never does.
 * @property look What's drawn differently from what the layout says.
 */
data class Item(
    val action: Action,
    val place: Place,
    val steering: Steering? = null,
    val groups: List<Int> = emptyList(),
    val full: Edge? = null,
    val press: Strength? = null,
    val end: Strength? = null,
    val turbo: Int? = action.usualTurbo,
    val feelsTurbo: Boolean = true,
    val alwaysTurbo: Boolean = true,
    val look: Look = Look(),
)

/** One of the user's own keys. Games can't see it, only the macro that a [Start] has for it. */
data class ExtraKey(val name: String) {
    companion object {
        /** As many as the real controllers with the most have. */
        const val MOST = 8

        /** Of its name, in letters. It has to fit on the key. */
        const val LONGEST = 4

        /** Until the user sets it up. */
        fun new(number: Int) = ExtraKey("M$number")
    }
}

/** How often a second turbo presses a button. */
object Turbo {
    /** Faster than that, games would miss some. */
    val RATES = 5..15
    const val USUAL_RATE = 10
    const val OFF = 0
}

/** The ready-made layout that a profile started from. */
enum class Preset { EMPTY, STANDARD, CONTROLLER, SIDE_BY_SIDE, SHOOTER, RACING, FIGHTING, LEVERLESS, SIX_BUTTONS, RETRO, TABLET }

/**
 * A controller as the user set it up.
 *
 * @property lights Null for the middle of the upper edge.
 * @property groupNames By the numbers in [Item.groups].
 * @property rumble What the phone makes of the game's rumble.
 * @property extras By [Action.Extra.number].
 * @property starts What starts which macro. Each [Start.by] is there once.
 * @property press How a press feels, for every button without its own.
 * @property blinks Whether buttons light up with every press of turbo. Otherwise they stay lit while they're held.
 * @property snaps Whether buttons line up with each other while they're moved in the editor.
 * @property turbo For every button without its own, while the turbo button is on. [Turbo.OFF] if there's none.
 * @property look For everything that a button doesn't have its own for.
 */
data class Profile(
    val id: String,
    val name: String,
    val preset: Preset,
    val items: List<Item>,
    val lights: Spot? = null,
    val lightsStyle: LightsStyle = LightsStyle.ICONS,
    val groupNames: Map<Int, String> = emptyMap(),
    val rumble: Rumble = Rumble(),
    val extras: Map<Int, ExtraKey> = emptyMap(),
    val turbo: Int = Turbo.USUAL_RATE,
    val snaps: Boolean = true,
    val blinks: Boolean = true,
    val press: Strength = Strength.MEDIUM,
    val starts: List<Start> = emptyList(),
    val look: Look = Look.USUAL,
    val showsPlayer: Boolean = true,
) {
    val hasTurboButton get() = items.any { it.action == Action.Turbo }

    /** What a button without its own turbo has. Null if none. */
    private val defaultTurbo get() = turbo.takeIf { hasTurboButton && it != Turbo.OFF }

    /** How fast [item] is. Null if it has no turbo. */
    fun turboOf(item: Item): Int? = if (!item.action.canRepeat) null else if (item.turbo == null) defaultTurbo else item.turbo.takeIf { it != Turbo.OFF }

    /** What [item] gets if the user turns its turbo on: the default, or the usual speed if that's off. */
    fun turnedOn(item: Item): Int? = if (turboOf(item) != null) item.turbo else if (defaultTurbo != null) null else Turbo.USUAL_RATE

    /** The same for how a press feels, from [Item.press] or [Item.end]. */
    fun turnedOn(own: Strength?): Strength? = if ((own ?: press) != Strength.OFF) own else if (press != Strength.OFF) null else Strength.MEDIUM

    /** How [item] is drawn in the end. */
    fun lookOf(item: Item) = item.look.over(look)

    /** The ids of all that are needed for it. */
    val pictures get() = (items.map { it.look } + look).flatMap { it.pictures }.toSet()
    val fonts get() = (items.map { it.look } + look).mapNotNull { it.fontFile }.toSet()

    fun extra(number: Int) = extras[number] ?: ExtraKey.new(number)

    fun startOf(by: Set<Action>) = starts.find { it.by == by }

    /** For exactly those that are in it. Nothing is left that only a missing one could start. */
    fun withExtras(): Profile {
        val keys = items.map { it.action }.filterIsInstance<Action.Extra>().distinct().sortedBy { it.number }
        return copy(extras = keys.associate { it.number to extra(it.number) }, starts = starts.filter { start -> start.by.all { it !is Action.Extra || it in keys } })
    }

    /** With a name for every group that hasn't got one, and none for those that are gone. */
    fun withGroupNames(): Profile {
        val groups = items.flatMap { it.groups }.distinct().sorted().associateWith { group -> items.filter { group in it.groups }.map { it.action } }.filterValues { it.size > 1 }
        val names = groupNames.filterKeys { it in groups }.toMutableMap()
        for ((group, actions) in groups) if (group !in names) {
            val usual = Presets.nameOf(actions)
            names[group] = if (usual == null) nextGroupName(names.values) else generateSequence(1) { it + 1 }.map { if (it == 1) usual else "$usual $it" }.first { it !in names.values }
        }
        return copy(groupNames = names)
    }

    /** For a group that the user made. */
    fun nextGroupName(taken: Collection<String> = groupNames.values) = generateSequence(1) { it + 1 }.map { "Group $it" }.first { it !in taken }

    /**
     * Its controls on a screen of this size, in pixels and in the order of [items]. They always stay on it, also if they were placed on a wider one.
     *
     * @param before How much room there is next to it, on the side of the camera. The same for [after].
     */
    fun layout(left: Float, top: Float, width: Float, height: Float, before: Float = 0f, after: Float = 0f): PadLayout {
        val unit = unit(width, height)
        val w = width / unit
        // On squarer screens, sit at the bottom where thumbs reach.
        val above = height / unit - HEIGHT
        return PadLayout(
            items.map { item ->
                val place = item.place
                val x = across(place.anchor, place.x, w)
                Control(
                    item.action,
                    left + within(x, place.halfWidth, -before / unit, w + after / unit) * unit,
                    top + within(place.y + above, place.halfHeight, 0f, HEIGHT + above) * unit,
                    place.halfWidth * unit,
                    place.halfHeight * unit,
                    place.round,
                    item.steering,
                    item.full,
                    item.press ?: press,
                    item.end ?: press,
                    turboOf(item),
                    item.feelsTurbo,
                    item.turbo != null && item.alwaysTurbo,
                    lookOf(item),
                    place.corners,
                )
            },
        )
    }

    /** Where the lights are in [area]. They stay on it too. */
    fun lights(area: Area, size: LightsSize): Control {
        val unit = unit(area.width, area.height)
        val spot = lights
        return Control(
            Action.DirectionPad, // Not used.
            if (spot == null) area.width / 2 else within(across(spot.anchor, spot.x, area.width / unit) * unit, size.halfWidth, -area.before, area.width + area.after),
            if (spot == null) size.top + size.halfHeight else within((spot.y - HEIGHT) * unit + area.height, size.halfHeight, 0f, area.height),
            size.halfWidth,
            size.halfHeight,
            round = false,
        )
    }

    companion object {
        /** The design's size in layout units. Wider screens get more space in the middle. */
        const val HEIGHT = 100f
        const val MIN_WIDTH = 178f

        /** How many pixels a layout unit has on a screen of this size. */
        fun unit(width: Float, height: Float) = min(height / HEIGHT, width / MIN_WIDTH)

        private fun across(anchor: Anchor, x: Float, width: Float) = when (anchor) {
            Anchor.LEFT -> x
            Anchor.CENTER -> width / 2 + x
            Anchor.RIGHT -> width - x
        }
    }
}

/** What the user typed as a name, or [before] if that's nothing. */
internal fun cleanName(typed: String, before: String, longest: Int = Profiles.LONGEST) = typed.trim().take(longest).trim().ifEmpty { before }

/** [wanted], or with the next number that isn't one of the [taken] names. Large and small letters are the same. */
internal fun freeName(wanted: String, taken: List<String>): String {
    val others = taken.map { it.lowercase() }
    if (wanted.lowercase() !in others) return wanted
    val number = wanted.substringAfterLast(' ', "").takeIf { it.length < 5 }?.toIntOrNull()
    val words = if (number == null) wanted else wanted.substringBeforeLast(' ')
    return generateSequence((number ?: 1) + 1) { it + 1 }.map { "$words $it" }.first { it.lowercase() !in others }
}

/** As close to [middle] as it can be without leaving the space from [low] to [high]. In the middle if it's larger than that. */
internal fun within(middle: Float, half: Float, low: Float, high: Float) =
    if (2 * half > high - low) (low + high) / 2 else middle.coerceIn(low + half, high - half)
