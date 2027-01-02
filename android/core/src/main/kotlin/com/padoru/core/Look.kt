package com.padoru.core

import kotlin.math.pow

/** What a button looks like before anything else is chosen. */
enum class Design {
    /** Only a thin line around it. */
    OUTLINE,

    /** Filled, without a line. */
    SOLID,

    /** Filled and with a line, like the controller in the PC app. */
    TESTER,
}

/** Which controller the signs are from. [OWN] is what the user typed. What games get is always the same. */
enum class Letters { XBOX, PLAYSTATION, NINTENDO, OWN }

/** Each kind of colour keeps its own opacity, so that changing between them brings it back. */
enum class Tone {
    AUTO, BLACK, WHITE, OTHER, PICTURE, XBOX, PLAYSTATION, NINTENDO;

    companion object {
        fun of(color: Int?) = when (color) {
            null, Look.NONE -> AUTO
            Look.BLACK -> BLACK
            Look.WHITE -> WHITE
            Look.PICTURE -> PICTURE
            Look.XBOX -> XBOX
            Look.PLAYSTATION -> PLAYSTATION
            Look.NINTENDO -> NINTENDO
            else -> OTHER
        }
    }
}

/**
 * How a button is drawn. Null is as the layout says. The layout's own has a design and letters, and null for colours that come by
 * themselves.
 *
 * What isn't used right now is kept, such as the [text] while there are other letters. See [current].
 *
 * @property text For [Letters.OWN].
 * @property fill As a colour, [NONE] for nothing at all, [PICTURE], or one of the [PRESETS]. The same for [outline] and [letterColor], but without pictures.
 * @property picture What it's filled with if that's [PICTURE].
 * @property fillSeen The opacity in percent for each kind of [fill]. All of it is seen if it isn't there. The same for [outlineSeen] and [letterSeen].
 * @property pressed What lights up while it's pressed: a colour, one of the [PRESETS], or [NONE] for no change. Null stands out by itself.
 * @property base What the inner circle of a stick moves in, and what's behind a cross, as in [fill]. The inner circle itself has the [fill].
 * @property font What [text] and the usual letters are written in.
 * @property letterSize In percent of the usual one. The same for signs.
 * @property ground What's behind all buttons, as in [fill]. Only for a layout, like [groundPicture] and [groundSeen].
 */
data class Look(
    val design: Design? = null, val letters: Letters? = null, val fill: Int? = null, val outline: Int? = null, val letterColor: Int? = null,
    val fillSeen: Map<Tone, Int> = emptyMap(), val outlineSeen: Map<Tone, Int> = emptyMap(), val letterSeen: Map<Tone, Int> = emptyMap(),
    val text: String? = null, val picture: Picture? = null,
    val ground: Int? = null, val groundPicture: Picture? = null, val groundSeen: Map<Tone, Int> = emptyMap(),
    val pressed: Int? = null, val base: Int? = null, val basePicture: Picture? = null, val baseSeen: Map<Tone, Int> = emptyMap(),
    val font: Font? = null, val letterSize: Int? = null,
) {
    val fillOpacity get() = fillSeen[Tone.of(fill)] ?: FULL
    val outlineOpacity get() = outlineSeen[Tone.of(outline)] ?: FULL
    val letterOpacity get() = letterSeen[Tone.of(letterColor)] ?: FULL
    val baseOpacity get() = baseSeen[Tone.of(base)] ?: FULL
    val groundOpacity get() = groundSeen[Tone.of(ground)] ?: FULL
    val hasLetters get() = letterColor != NONE

    /** For a layout. There, full is what it has anyway. A button needs to say so, as it would have the layout's otherwise. */
    fun withoutUsual(): Look {
        fun less(seen: Map<Tone, Int>) = seen.filterValues { it != FULL }
        return copy(fillSeen = less(fillSeen), outlineSeen = less(outlineSeen), letterSeen = less(letterSeen), groundSeen = less(groundSeen), baseSeen = less(baseSeen), font = font.takeIf { it != Font.USUAL }, letterSize = letterSize.takeIf { it != FULL })
    }

    /** Only what shows, without what's kept for later and without what's behind it. */
    val current: Look get() {
        fun only(seen: Map<Tone, Int>, color: Int?) = seen.filterKeys { it == Tone.of(color) }
        return Look(
            design, letters, fill, outline, letterColor, only(fillSeen, fill), only(outlineSeen, outline), only(letterSeen, letterColor),
            text.takeIf { letters == Letters.OWN }, picture.takeIf { fill == PICTURE },
            pressed = pressed, base = base, basePicture = basePicture.takeIf { base == PICTURE }, baseSeen = only(baseSeen, base), font = font, letterSize = letterSize,
        )
    }

    /** With what [before] kept, for a new start that shouldn't lose it. What isn't part of a design stays too, unless this is the layout's. */
    fun keeping(before: Look) = (if (design == null) this else copy(pressed = before.pressed, base = before.base, baseSeen = before.baseSeen, font = before.font, letterSize = before.letterSize)).copy(text = before.text, picture = before.picture, ground = before.ground, groundPicture = before.groundPicture, groundSeen = before.groundSeen, basePicture = before.basePicture)

    /** Each picture that's needed for it, also later. */
    val pictures get() = listOfNotNull(picture?.id, basePicture?.id, groundPicture?.id)

    /** The file that the user added for its letters, if any. */
    val fontFile get() = font?.takeIf { !it.isInApp }?.file

    /** With everything that this one leaves open. A design of its own brings its own colours too, or it would look like a mix of both. */
    fun over(layout: Look): Look {
        val below = if (design == null) layout else Look()
        fun seen(own: Int?, ownSeen: Map<Tone, Int>, color: Int?, colorSeen: Map<Tone, Int>): Map<Tone, Int> {
            val opacity = ownSeen[Tone.of(own)] ?: if (own == null) colorSeen[Tone.of(color)] else null
            return if (opacity == null) emptyMap() else mapOf(Tone.of(own ?: color) to opacity)
        }
        return Look(
            design ?: layout.design, letters ?: layout.letters, fill ?: below.fill, outline ?: below.outline, letterColor ?: below.letterColor,
            seen(fill, fillSeen, below.fill, below.fillSeen), seen(outline, outlineSeen, below.outline, below.outlineSeen), seen(letterColor, letterSeen, below.letterColor, below.letterSeen),
            text, if (fill == null) below.picture else picture,
            // These aren't part of a design.
            pressed = pressed ?: layout.pressed, base = base ?: layout.base, basePicture = if (base == null) layout.basePicture else basePicture, baseSeen = seen(base, baseSeen, layout.base, layout.baseSeen),
            font = font ?: layout.font, letterSize = letterSize ?: layout.letterSize,
        )
    }

    /** What's written on [action]. Null if it's a drawing, or nothing. */
    fun wordsOn(action: Action): String? {
        if (letters == Letters.OWN && !text.isNullOrBlank()) return text
        return when (letters) {
            Letters.PLAYSTATION -> if (action in FACE) null else PLAYSTATION_WORDS[action] ?: XBOX_WORDS[action]
            Letters.NINTENDO -> NINTENDO_WORDS[action] ?: XBOX_WORDS[action]
            else -> XBOX_WORDS[action]
        }
    }

    /**
     * The colours that [action] gets with this, which has to be a finished one.
     *
     * @param parts The colours of the visible part of its picture, all over the button. Null if there's none, or if it isn't loaded yet.
     */
    fun skin(action: Action, shades: Shades, parts: IntArray? = null): Skin {
        val seen = parts?.let(::average)
        val hasPicture = fill == PICTURE && seen != null
        val own = if (hasPicture) seen else presetOf(fill, action)?.fill ?: fill.takeIf(::isColor)
        val inside = if (fill == NONE) null else own ?: when (design) {
            Design.SOLID -> shades.key
            Design.TESTER -> shades.raised
            else -> null
        }
        // What's really seen there.
        val behind = if (inside == null) shades.background else mixed(inside, shades.background, fillOpacity)
        val usual = if (design == Design.SOLID && inside != null) null else shades.ring
        val isBlank = !hasLetters || !action.hasLetter
        val chosen = if (outline == NONE) null else presetOf(outline, action)?.on(shades.background) ?: outline.takeIf(::isColor) ?: usual
        // Or nothing would be left of it.
        val isLost = isBlank && !hasPicture && contrast(behind, shades.background) < SEEN && (chosen == null || contrast(mixed(chosen, shades.background, outlineOpacity), shades.background) < SEEN)
        val line = if (isLost) shades.ring else chosen?.let { faded(it, outlineOpacity) }
        val readable = if (own == null && contrast(shades.text, behind) >= READABLE) shades.text else blackOrWhite(behind)
        val preset = presetOf(letterColor, action)?.on(behind)
        val letter = preset ?: letterColor.takeIf(::isColor) ?: readable
        // What the user chose always counts, so if it could be hard to see, it gets an edge. A picture can be anything there.
        val isHard = hasPicture || preset != null && contrast(preset, behind) < READABLE || shades.textEdge != null && (inside == null || fillOpacity < FULL / 2)
        val letterEdge = if (isHard) faded(blackOrWhite(letter), letterOpacity) else null
        // A chosen colour is taken as it is.
        val edge = shades.edge?.takeIf { line != null && chosen == usual && !isLost }?.let { faded(it, outlineOpacity) }
        val up = Colours(inside?.takeIf { !hasPicture }?.let { faded(it, fillOpacity) }, line, faded(letter, letterOpacity), if (own == null) shades.ring else readable, hasPicture, edge, letterEdge)

        val isUsual = contrast(shades.text, behind) >= DIFFERENT
        val lit = presetOf(pressed, action)?.fill ?: pressed.takeIf(::isColor)
        val onPressed = if (lit != null) blackOrWhite(lit) else if (isUsual) shades.background else shades.text
        // Never see-through, as it has to be noticed. The line stays, or the button would seem to change its size.
        val down = if (pressed == NONE) up else Colours(lit ?: if (isUsual) shades.text else shades.background, line, onPressed, onPressed, edge = edge)

        val round = if (base == null) faded(shades.well, fillOpacity).takeIf { design == Design.SOLID && fill != NONE } else base.takeIf(::isColor)?.let { faded(it, baseOpacity) }
        val around = Colours(round, line, letter, letter, base == PICTURE, edge)
        val knob = if (fill == NONE || hasPicture) null else own ?: when (design) {
            Design.SOLID -> shades.knob
            Design.TESTER -> shades.fill
            else -> shades.background
        }
        return Skin(up, down, around, Colours(knob?.let { faded(it, fillOpacity) }, line, letter, letter, hasPicture, edge), behind)
    }

    /** One colour of a controller, for a dark and for a light button, and as a filling. */
    private class Hue(val light: Int, val dark: Int, val fill: Int) {
        /** The one that can be read better there. */
        fun on(color: Int) = if (contrast(light, color) >= contrast(dark, color)) light else dark
    }

    companion object {
        /** See-through. */
        const val NONE = 0

        // Not colours, as those are never see-through. What the files call them is in [ProfileFile].
        const val PICTURE = 1
        const val XBOX = 2
        const val PLAYSTATION = 3
        const val NINTENDO = 4

        /** The colours of a whole controller, for A, B, X and Y. */
        val PRESETS = listOf(XBOX, PLAYSTATION, NINTENDO)
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()

        fun isColor(value: Int?) = value != null && value ushr 24 == 0xFF

        /** What a layout starts with. */
        val USUAL = Look(Design.OUTLINE, Letters.XBOX)

        /** The buttons that other controllers have other signs for. */
        val FACE = listOf(Button.A, Button.B, Button.X, Button.Y).map(Action::Press)

        private val XBOX_WORDS: Map<Action, String> = (FACE + Action.Press(Button.LB) + Action.Press(Button.RB)).associateWith { it.button.name } +
            mapOf(Action.Press(Button.LS) to "L3", Action.Press(Button.RS) to "R3", Action.Trigger(left = true) to "LT", Action.Trigger(left = false) to "RT")

        private fun shoulders(lb: String, rb: String, lt: String, rt: String): Map<Action, String> =
            mapOf(Action.Press(Button.LB) to lb, Action.Press(Button.RB) to rb, Action.Trigger(left = true) to lt, Action.Trigger(left = false) to rt)
        private val PLAYSTATION_WORDS = shoulders("L1", "R1", "L2", "R2")

        /** In the same places, they're the other way round. */
        private val NINTENDO_WORDS: Map<Action, String> = shoulders("L", "R", "ZL", "ZR") + FACE.zip(listOf("B", "A", "Y", "X"))

        /** Whether the sets of [Letters] differ there. */
        fun hasSigns(action: Action) = action in NINTENDO_WORDS

        private val GREEN = Hue(0xFF6BCB4B.toInt(), 0xFF107C10.toInt(), 0xFF4CAF50.toInt())
        private val RED = Hue(0xFFF4685F.toInt(), 0xFFB3141D.toInt(), 0xFFE53935.toInt())
        private val BLUE = Hue(0xFF4FA8F5.toInt(), 0xFF0B5CAD.toInt(), 0xFF1E88E5.toInt())
        private val YELLOW = Hue(0xFFF5C518.toInt(), 0xFFAD8100.toInt(), 0xFFFDD835.toInt())
        private val PINK = Hue(0xFFF48FCB.toInt(), 0xFFB03A86.toInt(), 0xFFEC78B9.toInt())
        private val TEAL = Hue(0xFF40C4A0.toInt(), 0xFF00796B.toInt(), 0xFF2BB59A.toInt())

        /** For [FACE], by where each is: below, right, left and above. */
        private val COLOURS = mapOf(XBOX to listOf(GREEN, RED, BLUE, YELLOW), PLAYSTATION to listOf(BLUE, RED, PINK, TEAL), NINTENDO to listOf(YELLOW, RED, GREEN, BLUE))

        private fun presetOf(value: Int?, action: Action) = COLOURS[value]?.getOrNull(FACE.indexOf(action))

        // As contrasts, where 1 is the same colour and 21 is black on white.
        private const val SEEN = 1.1
        private const val DIFFERENT = 2.0
        private const val READABLE = 2.5

        /** Which part of [colors] a line of [color] would be lost on. */
        fun unseen(color: Int, colors: IntArray) = colors.count { contrast(color, it) < READABLE } / colors.size.toDouble()

        /** What they look like from afar. */
        fun average(colors: IntArray): Int {
            fun part(shift: Int) = (colors.sumOf { (it shr shift and 0xFF).toLong() } / colors.size).toInt() shl shift
            return BLACK or part(16) or part(8) or part(0)
        }

        /** Which of them can be read better on [color]. */
        fun blackOrWhite(color: Int) = if (contrast(color, BLACK) >= contrast(color, WHITE)) BLACK else WHITE

        /** In percent. Less than the least couldn't be told from nothing. */
        val OPACITIES = 5..100
        val LETTER_SIZES = 50..150
        const val FULL = 100

        private fun faded(color: Int, opacity: Int) = color and 0xFFFFFF or (opacity * 255 / 100 shl 24)

        /** How [color] looks on [background]. */
        fun mixed(color: Int, background: Int, opacity: Int): Int {
            fun part(shift: Int) = ((color shr shift and 0xFF) * opacity + (background shr shift and 0xFF) * (100 - opacity)) / 100 shl shift
            return BLACK or part(16) or part(8) or part(0)
        }

        /** As the rules for accessible websites work it out. */
        fun contrast(a: Int, b: Int): Double {
            val one = brightness(a)
            val other = brightness(b)
            return (maxOf(one, other) + 0.05) / (minOf(one, other) + 0.05)
        }

        private fun brightness(color: Int): Double {
            fun part(shift: Int) = ((color shr shift and 0xFF) / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
            return 0.2126 * part(16) + 0.7152 * part(8) + 0.0722 * part(0)
        }
    }
}

/** Whether something is written on it. */
val Action.hasLetter get() = this !is Action.Stick && this != Action.DirectionPad

/**
 * The greys of the app, in dark or in light.
 *
 * @property key A solid button. Its stick is a [knob] in a [well].
 * @property edge What a [ring] needs next to it, as it's on something that's dark in one place and light in another. The same for [textEdge].
 */
data class Shades(
    val background: Int, val raised: Int, val fill: Int, val key: Int, val well: Int, val knob: Int, val ring: Int, val text: Int,
    val edge: Int? = null, val textEdge: Int? = null,
) {
    /**
     * The same for what's really behind the button. Nothing may be lost on it.
     *
     * @param parts The colours all over the button if it's a picture. Then lines are always black or white, and fillings stay, or
     *   buttons next to each other would differ.
     */
    fun on(behind: Int, parts: IntArray? = null): Shades {
        val isPicture = parts != null
        val text = if (Look.contrast(text, behind) >= CLEAR) text else Look.blackOrWhite(behind)
        fun seen(color: Int) = if (isPicture || Look.contrast(color, behind) >= APART) color else Look.mixed(text, behind, 22)
        // Where most of it is seen, and with an edge for the rest.
        val line = if (parts == null) null else listOf(Look.BLACK, Look.WHITE).minBy { Look.unseen(it, parts) }
        fun edgeFor(color: Int) = if (parts != null && Look.unseen(color, parts) > FEW) Look.blackOrWhite(color) else null
        return copy(
            background = behind, raised = seen(raised), fill = seen(fill), key = seen(key), knob = seen(knob),
            ring = line ?: if (Look.contrast(ring, behind) >= LINE) ring else Look.blackOrWhite(behind), text = text,
            edge = line?.let(::edgeFor), textEdge = edgeFor(text),
        )
    }

    private companion object {
        // As contrasts, see [Look.contrast].
        const val CLEAR = 4.5
        const val LINE = 2.5
        const val APART = 1.15

        /** As a part of all. */
        const val FEW = 0.04
    }
}

/**
 * @property mark For what's drawn besides the letter, such as the end of a linear trigger. Null is see-through for the others.
 * @property hasPicture Whether the button's picture is inside.
 * @property edge Around the outline, so that it's seen on both dark and light. Null if it is anyway. The same for [letterEdge].
 */
data class Colours(val fill: Int?, val outline: Int?, val letter: Int, val mark: Int, val hasPicture: Boolean = false, val edge: Int? = null, val letterEdge: Int? = null)

/**
 * All the colours of one button.
 *
 * @property base What the [knob] of a stick moves in, and what's behind a cross.
 * @property behind What its letter is seen on.
 */
data class Skin(val up: Colours, val down: Colours, val base: Colours, val knob: Colours, val behind: Int)

/** Whether it has a place around it, for a thumb that moves. */
val Action.hasBase get() = this is Action.Stick || this == Action.DirectionPad

/**
 * One thing about a [Look] that can be chosen.
 *
 * @property isFor Whether a control has it.
 */
class LookPart<T : Any>(val isFor: (Action) -> Boolean, val of: (Look) -> T?, val with: Look.(T?) -> Look) {
    companion object {
        private val ANY = { _: Action -> true }
        private val LETTER = Action::hasLetter
        private val ROUND = Action::hasBase
        val DESIGN = LookPart(ANY, Look::design) { copy(design = it) }

        /** Choosing some also shows them. */
        val LETTERS = LookPart(LETTER, Look::letters) { copy(letters = it, letterColor = letterColor.takeIf { color -> color != Look.NONE }) }
        val TEXT = LookPart(LETTER, { look -> look.text.takeIf { look.letters == Letters.OWN } }) { if (it.isNullOrBlank()) copy(letters = null, text = null) else copy(letters = Letters.OWN, text = it.trim()) }
        val FONT = LookPart(LETTER, Look::font) { copy(font = it) }
        val LETTER_SIZE = LookPart(LETTER, Look::letterSize) { copy(letterSize = it) }
        val FILL = LookPart(ANY, Look::fill) { copy(fill = it) }
        val OUTLINE = LookPart(ANY, Look::outline) { copy(outline = it) }
        val LETTER_COLOR = LookPart(LETTER, Look::letterColor) { copy(letterColor = it) }
        /** Sticks move, so they don't light up. */
        val PRESSED = LookPart({ it !is Action.Stick }, Look::pressed) { copy(pressed = it) }
        val BASE = LookPart(ROUND, Look::base) { copy(base = it) }
        val GROUND = LookPart(ANY, Look::ground) { copy(ground = it) }

        /** Setting one also chooses it. */
        val FILL_PICTURE = LookPart(ANY, { look -> look.picture.takeIf { look.fill == Look.PICTURE } }) { copy(fill = Look.PICTURE, picture = it) }
        val BASE_PICTURE = LookPart(ROUND, { look -> look.basePicture.takeIf { look.base == Look.PICTURE } }) { copy(base = Look.PICTURE, basePicture = it) }
        val GROUND_PICTURE = LookPart(ANY, { look -> look.groundPicture.takeIf { look.ground == Look.PICTURE } }) { copy(ground = Look.PICTURE, groundPicture = it) }

        // For the colour that's chosen right now.
        val FILL_OPACITY = opacity(ANY, Look::fillSeen, Look::fill) { copy(fillSeen = it) }
        val OUTLINE_OPACITY = opacity(ANY, Look::outlineSeen, Look::outline) { copy(outlineSeen = it) }
        val LETTER_OPACITY = opacity(LETTER, Look::letterSeen, Look::letterColor) { copy(letterSeen = it) }
        val BASE_OPACITY = opacity(ROUND, Look::baseSeen, Look::base) { copy(baseSeen = it) }
        val GROUND_OPACITY = opacity(ANY, Look::groundSeen, Look::ground) { copy(groundSeen = it) }

        private fun opacity(isFor: (Action) -> Boolean, seen: (Look) -> Map<Tone, Int>, color: (Look) -> Int?, with: Look.(Map<Tone, Int>) -> Look) =
            LookPart<Int>(isFor, { seen(it)[Tone.of(color(it))] }) { value -> with(Tone.of(color(this)).let { tone -> if (value == null) seen(this) - tone else seen(this) + (tone to value) }) }
    }
}
