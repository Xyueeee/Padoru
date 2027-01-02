package com.padoru.controller

import android.content.Context
import android.graphics.Typeface
import android.text.InputFilter
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.padoru.controller.EditorPages.Kind
import com.padoru.core.Action
import com.padoru.core.Anchor
import com.padoru.core.Area
import com.padoru.core.Box
import com.padoru.core.Button
import com.padoru.core.Editor
import com.padoru.core.Fit
import com.padoru.core.Font
import com.padoru.core.Item
import com.padoru.core.Letters
import com.padoru.core.Look
import com.padoru.core.LookPart
import com.padoru.core.Member
import com.padoru.core.Picture
import com.padoru.core.Place
import com.padoru.core.ProfileFile
import com.padoru.core.Shape
import com.padoru.core.Skin
import com.padoru.core.Style
import com.padoru.core.Tone
import com.padoru.core.Touched
import kotlin.math.roundToInt

/** The pages for how buttons are drawn: those that are selected, or all of the layout if none are. */
class LookPage(private val context: Context, private val host: EditorPages.Host, private val pages: EditorPages) {

    /** A colour that can be chosen. [page] has the usual ones, and [any] all others. */
    private inner class Hue(
        val part: LookPart<Int>, val opacity: LookPart<Int>?, val title: Int, val icon: Int, val page: Kind, val any: Kind,
        val picture: LookPart<Picture>? = null, val place: Kind? = null, val rest: Kind? = null, val anyRest: Kind? = null, val kept: (Look) -> Picture? = { null },
    ) {
        /** What's behind the buttons always fills the screen, so there's nothing behind it that could be seen. */
        val isGround = part === LookPart.GROUND

        /** One for each, as it stays on the page while its sliders are moved. */
        val picker by lazy {
            ColorView(context, !isGround && opacity != null) { color, seen, isDone ->
                change(isDone) {
                    it.slide(part, color)
                    if (seen != null && opacity != null) it.slide(opacity, seen)
                }
            }
        }
        val slider by lazy { OpacityView(context) { seen, isDone -> change(isDone) { it.slide(opacity!!, seen) } } }
        val tiles by lazy { TilesView(context) }

        /** What's ready to use, and how much of it is seen. */
        val choices by lazy {
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(tiles)
                if (opacity != null) addView(slider)
            }
        }
        val zoom by lazy { Slider(context, R.string.picture_zoom, LARGEST - SMALLEST) { at, isDone -> change(isDone) { editor -> placeOf(editor)?.let { now -> zoomed(editor, now, (SMALLEST + at) / 100f) } } } }

        /** For what's around the picture. */
        val restPicker by lazy { ColorView(context, false) { color, _, isDone -> change(isDone) { editor -> placeOf(editor)?.let { editor.slide(picture!!, it.copy(rest = color)) } } } }
        val view by lazy { PictureView(context) { new, isDone -> change(isDone) { it.slide(picture!!, new) } } }

        /** The sliders of the picture's page. */
        val sliders by lazy {
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(FrameLayout(context).apply { (8 * resources.displayMetrics.density).toInt().let { setPadding(it, 0, it, 0) }; addView(zoom) })
                addView(placeOpacity)
            }
        }
        val placeOpacity by lazy { OpacityView(context) { seen, isDone -> change(isDone) { it.slide(opacity!!, seen) } } }

        fun placeOf(editor: Editor) = editor.now(picture!!).keys.firstNotNullOfOrNull { it }

        /** Around the middle of the picture's part that's seen, which is the same for every size. */
        private fun zoomed(editor: Editor, now: Picture, to: Float) {
            val found = images.find(now.id) ?: return
            editor.slide(picture!!, now.zoomed(to, Box(0f, 0f, FRAME, if (isGround) FRAME * host.area.height / host.area.width else FRAME), found.width, found.height))
        }

        /** All of it is one step, which ends once it's done. */
        private fun change(isDone: Boolean, what: (Editor) -> Unit) = if (isDone) use { what(it); it.release() } else slide(what)
    }

    private val images = (context.applicationContext as PadoruApp).pictures
    private val ground = Ground(context)
    private val letterColor = Hue(LookPart.LETTER_COLOR, LookPart.LETTER_OPACITY, R.string.letter_color, R.drawable.ic_letter_color, Kind.LETTER_COLOR, Kind.ANY_LETTER_COLOR)
    private val fill = Hue(LookPart.FILL, LookPart.FILL_OPACITY, R.string.fill, R.drawable.ic_fill, Kind.FILL, Kind.ANY_FILL, LookPart.FILL_PICTURE, Kind.PICTURE, Kind.REST, Kind.ANY_REST, { it.picture })

    /** What a stick moves in, and what's behind a D-pad. */
    private val around = Hue(LookPart.BASE, LookPart.BASE_OPACITY, R.string.outer_circle, R.drawable.ic_stick_outer, Kind.BASE, Kind.ANY_BASE, LookPart.BASE_PICTURE, Kind.BASE_PICTURE, Kind.BASE_REST, Kind.ANY_BASE_REST, { it.basePicture })
    private val outline = Hue(LookPart.OUTLINE, LookPart.OUTLINE_OPACITY, R.string.outline_color, R.drawable.ic_outline, Kind.OUTLINE, Kind.ANY_OUTLINE)
    private val pressed = Hue(LookPart.PRESSED, null, R.string.pressed_color, R.drawable.ic_press, Kind.PRESSED, Kind.ANY_PRESSED)
    private val behind = Hue(LookPart.GROUND, LookPart.GROUND_OPACITY, R.string.ground, R.drawable.ic_ground, Kind.GROUND, Kind.ANY_GROUND, LookPart.GROUND_PICTURE, Kind.GROUND_PICTURE, Kind.GROUND_REST, Kind.ANY_GROUND_REST, { it.groundPicture })

    private class Asked {
        /** What went wrong, until something else is opened. */
        var problem: Int? = null
        var isOpening = false
    }

    /** How it's going with the picture or font that the user is choosing. Shared with the page that takes over, as the answer can come after that. */
    private var asked = Asked()

    /** A new button until it's added, so that it can be changed like those that are there. */
    private var trying: Editor? = null
    val isTrying get() = trying != null

    private fun use(what: (Editor) -> Unit) = trying?.let { what(it); pages.update() } ?: host.use(what)

    private fun slide(what: (Editor) -> Unit) = trying?.let { what(it); pages.update() } ?: host.slide(what)

    private fun previewOf(editor: Editor) = if (editor === trying) editor.previewOf(editor.profile.items.single()) else editor.preview

    private fun statusIn(editor: Editor) = if (editor === trying) Shown.NOT else pages.statusIn(editor)

    /** Called before any page opens. */
    fun opening(kind: Kind) {
        asked.problem = null
        if (kind != Kind.ADD_ONE && !isLook(kind)) trying = null
    }

    /** See [EditorPages.take]. */
    fun take(old: LookPage) {
        trying = old.trying
        asked = old.asked
    }

    /** Whether it's one of the pages that buttons and new ones share. */
    private fun isLook(kind: Kind): Boolean = kind == Kind.LOOK || kind.from?.let(::isLook) == true

    /** Whether what's selected has more than its look to choose. */
    private fun hasShapes(editor: Editor) = editor.shapes.size > 1

    /** In one line, for the row that opens all of this. */
    fun styleNow(editor: Editor) = if (hasShapes(editor)) context.getString(R.string.two_values, shapeNow(editor), (if (editor.hasOwnLook) now(editor) else text(R.string.look_same)).replaceFirstChar { it.lowercase() }) else now(editor)

    /** The same for only the look. */
    private fun now(editor: Editor): String {
        if (editor.selected.isEmpty()) return nameOf(editor.profile.look)
        val own = editor.selected.map { editor.profile.items[it].look }.distinct()
        return if (own.size > 1) text(R.string.look_different) else if (own.single().current == Look()) context.getString(R.string.look_same_now, nameOf(editor.profile.look)) else nameOf(own.single())
    }

    /** A ready-made one, or what the user made of it. */
    private fun nameOf(look: Look) = Style.of(look)?.let(::nameOf) ?: text(R.string.look_own_mix)

    /** In one line, for what's selected. */
    private fun shapeNow(editor: Editor) = when {
        editor.places.all { it.isOval } -> text(R.string.shape_oval)
        else -> editor.shape.singleOrNull()?.let(::nameOf) ?: text(R.string.look_different)
    }

    /** Once anything of it isn't the layout's. */
    private fun own(editor: Editor) = pages.ownNote(editor.hasOwnLook, R.string.overrides_style)

    private val tiles = TilesView(context)
    private val shapeTiles by lazy { TilesView(context, isLarge = true) }
    private val letterTiles by lazy { TilesView(context) }
    private val letterSize by lazy {
        Slider(context, R.string.letter_size, Look.LETTER_SIZES.last - Look.LETTER_SIZES.first) { at, isDone ->
            val size = Look.LETTER_SIZES.first + at
            if (isDone) use { it.slide(LookPart.LETTER_SIZE, size); it.release() } else slide { it.slide(LookPart.LETTER_SIZE, size) }
        }
    }

    /** The boxes, and how large it all is. */
    private val letterChoices by lazy {
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(letterTiles)
            addView(FrameLayout(context).apply { (8 * resources.displayMetrics.density).toInt().let { setPadding(it, 0, it, 0) }; addView(letterSize) })
        }
    }

    fun start(action: Action, editor: Editor) {
        trying = editor.trying(editor.usual(action))
        pages.open(Kind.ADD_ONE)
    }

    /** Where back leads to from there. */
    val newFrom get() = if (trying?.profile?.items?.single()?.action is Action.Extra) Kind.ADD_EXTRA else Kind.ADD_BUTTON

    /** A button to add, with everything that it can look like. */
    private fun one(editor: Editor): Side {
        val own = trying ?: editor.trying(editor.usual(Action.Press(Button.A))).also { trying = it }
        val item = own.profile.items.single()
        val shapes = own.shapes
        tiles.show(listOfNotNull(
            if (shapes.size < 2) null else Tiles(text(R.string.shape), shapes.map { shape ->
                tile(editor, nameOf(shape), listOf(item.copy(place = shape.of(item.place))), item.place.shape == shape).onTap { use { it.shape(shape) } }
            }),
            Tiles(text(R.string.style), styles(own, listOf(item), { isNow(item.look, it) }) { style -> use { it.style(style) } }),
        ))
        // It adds what's chosen by then, as an icon that looks the same keeps what it did first.
        return Side(
            pages.nameOf(Member(item.action, null)), listOf(pages.header(R.string.customise)) + topics(own) + own(own) + unreadable(own) + pages.note("later", R.string.add_later), previewOf(own), tiles,
            actions = listOf(pages.add(pages.nameOf(Member(item.action, null)), 1, editor) { it.add(trying?.profile?.items?.single() ?: item) }), status = Shown.NOT,
        )
    }

    /** Null is the layout's. */
    private fun isNow(look: Look, style: Style?) = if (style == null) look.current == Look() else Style.of(look) == style

    private fun tile(editor: Editor, name: String, items: List<Item>, isChosen: Boolean, isPressed: Boolean = false) =
        Tile(name, items, editor.profile.look, editor.profile.copy(items = emptyList(), starts = emptyList()), isChosen, isPressed = isPressed)

    /** The layout's look first, unless it's what's being changed, and then all that [items] can have. */
    private fun styles(editor: Editor, items: List<Item>, isChosen: (Style?) -> Boolean, choose: (Style?) -> Unit): List<Tile> {
        val all = Style.all(items.any { it.action in Look.FACE })
        return (if (editor.selected.isEmpty()) all else listOf(null) + all).map { style ->
            tile(editor, if (style == null) text(R.string.look_same) else nameOf(style), items.map { it.copy(look = (style?.look ?: Look()).keeping(it.look)) }, isChosen(style)).onTap { choose(style) }
        }
    }

    /** For buttons that are there already. Those of A, B, X and Y stand for the layout, as they show the most. */
    private fun styles(editor: Editor): TilesView {
        val isLayout = editor.selected.isEmpty()
        // A layout's own colours are the same for all, so they come from the look itself.
        val shown = if (isLayout) Look.FACE.map { Item(it, ANYWHERE, look = editor.profile.look) } else examples(editor, LookPart.DESIGN)
        val looks = if (isLayout) listOf(editor.profile.look) else editor.selected.map { editor.profile.items[it].look }
        tiles.show(listOf(Tiles(null, styles(editor, shown, { style -> looks.all { isNow(it, style) } }) { style -> use { it.style(style) } })))
        return tiles
    }

    /** What stands for everything that's selected and has [part]. */
    private fun examples(editor: Editor, part: LookPart<*>): List<Item> {
        val which = editor.selected.sorted().map { editor.profile.items[it] }.filter { part.isFor(it.action) }
        if (which.size < 2 || !editor.hasFace || part === LookPart.BASE) return which.take(1)
        return Look.FACE.map { face -> Item(face, ANYWHERE, look = (which.find { it.action == face } ?: which.first { it.action in Look.FACE }).look) }
    }

    /** How that would look with [value]. */
    private fun <T : Any> example(editor: Editor, part: LookPart<T>, value: T?, name: String, isChosen: Boolean): Tile {
        val layout = editor.profile
        val isPressed = part === LookPart.PRESSED
        if (editor.selected.isNotEmpty()) return tile(editor, name, examples(editor, part).map { it.copy(look = part.with(it.look, value)) }, isChosen, isPressed)
        val items = if (part === LookPart.BASE) listOf(Item(Action.Stick(left = true), ANYWHERE)) else Look.FACE.map { Item(it, ANYWHERE) }
        return Tile(name, items, part.with(layout.look, value), layout.copy(items = emptyList(), starts = emptyList()), isChosen, isPressed = isPressed)
    }

    private fun shapes(editor: Editor): Side {
        val items = editor.selected.sorted().map { editor.profile.items[it] }
        val first = items.firstOrNull()
        shapeTiles.show(listOf(Tiles(null, editor.shapes.map { shape ->
            tile(editor, nameOf(shape), listOfNotNull(first?.let { it.copy(place = shape.of(it.place)) }), editor.shape == setOf(shape)).onTap { use { it.shape(shape) } }
        })))
        return Side(text(R.string.shape), listOf(pages.note("size", R.string.shape_note)), editor.preview, shapeTiles, status = pages.statusIn(editor))
    }

    /** @param field What's typed into, if it's that page. */
    fun side(kind: Kind, now: Editor, field: View?): Side = (trying ?: now).let { editor -> when (kind) {
        Kind.ADD_ONE -> one(now)
        Kind.SHAPE -> shapes(editor)
        Kind.LETTERS -> letters(editor)
        Kind.FONT -> fontPage(editor)
        Kind.DELETE_FONT -> deleteFont(editor)
        Kind.LETTER_COLOR -> colors(editor, letterColor)
        Kind.FILL -> colors(editor, fill)
        Kind.OUTLINE -> colors(editor, outline)
        Kind.ANY_LETTER_COLOR -> any(editor, letterColor)
        Kind.ANY_FILL -> any(editor, fill)
        Kind.ANY_OUTLINE -> any(editor, outline)
        Kind.BASE -> colors(editor, around)
        Kind.ANY_BASE -> any(editor, around)
        Kind.BASE_PICTURE -> picture(editor, around)
        Kind.BASE_REST -> rest(editor, around)
        Kind.ANY_BASE_REST -> anyRest(editor, around)
        Kind.PRESSED -> colors(editor, pressed)
        Kind.ANY_PRESSED -> any(editor, pressed)
        Kind.GROUND -> colors(editor, behind)
        Kind.ANY_GROUND -> any(editor, behind)
        Kind.PICTURE -> picture(editor, fill)
        Kind.GROUND_PICTURE -> picture(editor, behind)
        Kind.REST -> rest(editor, fill)
        Kind.GROUND_REST -> rest(editor, behind)
        Kind.ANY_REST -> anyRest(editor, fill)
        Kind.ANY_GROUND_REST -> anyRest(editor, behind)
        Kind.TEXT -> side(editor, R.string.letters_own, listOf(pages.note("about", R.string.letters_own_about)), LookPart.LETTERS, field)
        else -> side(editor, R.string.style, all(editor), LookPart.DESIGN, styles(editor))
    } }

    private fun side(editor: Editor, title: Int, rows: List<Row>, part: LookPart<*>, picker: View? = null) = Side(
        text(title), rows, previewOf(editor), picker, status = statusIn(editor),
        marked = if (part === LookPart.PRESSED) pressing(editor.selected.ifEmpty { editor.profile.items.indices.toSet() }.map { editor.profile.items[it] }) else Touched(),
        numbers = if (editor.now(part).size > 1) editor.numbers else emptyList(),
    )

    private fun all(editor: Editor): List<Row> {
        val shape = if (editor.selected.isEmpty() || !hasShapes(editor)) null else pages.topic(R.string.shape, shapeNow(editor), R.drawable.ic_shape) { pages.open(Kind.SHAPE) }
        return own(editor) + pages.header(R.string.customise) + listOfNotNull(shape) + topics(editor) + unreadable(editor) + listOfNotNull(
            if (editor.selected.isEmpty() && editor.profile.items.any { it.look.current != Look() }) pages.passingNote("own", R.string.look_some_own) else null,
        )
    }

    private fun topics(editor: Editor) = listOfNotNull(
        if (editor.hasLetters) pages.topic(R.string.letters, lettersNow(editor), R.drawable.ic_letters) { pages.open(Kind.LETTERS) } else null,
        if (editor.hasLetters) topic(editor, letterColor) else null,
        topic(editor, fill),
        if (editor.has(LookPart.BASE)) topic(editor, around) else null,
        topic(editor, outline),
        if (editor.has(LookPart.PRESSED)) topic(editor, pressed) else null,
        if (editor.selected.isEmpty()) topic(editor, behind) else null,
    )

    private fun lettersNow(editor: Editor): String {
        if (isHidden(editor)) return text(R.string.color_none)
        val own = editor.now(LookPart.TEXT).keys.singleOrNull()
        return if (own != null) own else now(editor, LookPart.LETTERS, ::nameOf)
    }

    private fun isHidden(editor: Editor) = editor.now(LookPart.LETTER_COLOR).keys == setOf(Look.NONE)

    /** With the colour itself in front, if it's one. */
    private fun topic(editor: Editor, hue: Hue) = pages.topic(titleOf(editor, hue), withOpacity(editor, hue).let { if (isForSticksToo(editor, hue)) context.getString(R.string.fill_sticks_short, it) else it }, if (editor.now(hue.part).keys == setOf(Look.PICTURE)) R.drawable.ic_picture else if (isInner(editor, hue)) R.drawable.ic_stick_inner else hue.icon) { pages.open(hue.page) }
        .let { row -> row.copy(swatch = colorNow(editor, hue.part)).also { it.onTap = row.onTap } }

    /** Whether that's the inner circle of some of what's changed, and all of the rest. */
    private fun isForSticksToo(editor: Editor, hue: Hue) = hue === fill && !editor.isSticks && editor.has(LookPart.BASE)

    /** A stick's fill is only the circle that moves. */
    private fun isInner(editor: Editor, hue: Hue) = hue === fill && editor.isSticks

    private fun titleOf(editor: Editor, hue: Hue) = if (isInner(editor, hue)) R.string.inner_circle else if (hue === around && !editor.isSticks) R.string.stick_outer_circle else hue.title

    private fun withOpacity(editor: Editor, hue: Hue): String {
        val name = now(editor, hue.part, ::nameOf)
        val seen = opacityNow(editor, hue)
        return if (seen == null || seen == Look.FULL || !isDrawn(editor, hue)) name else context.getString(R.string.two_values, name, context.getString(R.string.percent, seen))
    }

    /** Null if they differ. */
    private fun opacityNow(editor: Editor, hue: Hue): Int? = hue.opacity?.let { part -> editor.now(part).keys.map { it ?: Look.FULL }.distinct().singleOrNull() }

    /** Those that are about what's changed now, with their colours. */
    private fun skins(editor: Editor): List<Pair<Look, Skin>> {
        val controls = editor.controls
        val area = host.area
        return editor.selected.ifEmpty { controls.indices.toSet() }.map { i ->
            val c = controls[i].let { it.copy(cx = it.cx + area.before) }
            c.look to ground.skinOf(editor.profile.look, c, area.before + area.width + area.after, area.height).first
        }
    }

    /** Whether there's anything that could be see-through. */
    private fun isDrawn(editor: Editor, hue: Hue): Boolean = when (hue) {
        behind -> editor.profile.look.ground == Look.PICTURE
        letterColor -> !isHidden(editor)
        around -> skins(editor).any { (_, skin) -> skin.base.fill != null || skin.base.hasPicture }
        pressed -> false
        fill -> skins(editor).any { (_, skin) -> skin.up.fill != null || skin.knob.fill != null || skin.up.hasPicture }
        else -> skins(editor).any { (_, skin) -> skin.up.outline != null }
    }

    private fun colorNow(editor: Editor, part: LookPart<Int>) = editor.now(part).keys.singleOrNull()?.takeIf(Look::isColor)

    private fun <T : Any> now(editor: Editor, part: LookPart<T>, name: (T?) -> String): String {
        val now = editor.now(part).keys
        if (now.size > 1) return text(R.string.look_different)
        val value = name(now.single())
        return if (editor.selected.isNotEmpty() && editor.own(part) == setOf(null) && !hasOwnDesign(editor, part)) context.getString(R.string.look_same_now, value) else value
    }

    /**
     * All that's ready to use, as it would look. For buttons, the layout's comes first.
     *
     * @param isOff Whether something else is chosen, whatever [part] says.
     */
    private fun <T : Any> choices(editor: Editor, part: LookPart<T>, all: List<T>, isOff: Boolean = false, name: (T?) -> String): List<Tile> {
        val isLayout = editor.selected.isEmpty()
        val now = editor.now(part).keys
        val isLayouts = !isLayout && editor.own(part) == setOf(null)
        val first = if (isLayout && part === LookPart.LETTERS) emptyList() else listOf<T?>(null)
        return (first + all).map { value ->
            // What's equal is ticked, even if it's the layout's for some and their own for others.
            val isChosen = if (value == null && !isLayout) isLayouts else !isLayouts && now.size == 1 && now.single() == value
            val called = if (value != null || isLayout) name(value) else if (hasOwnDesign(editor, part)) text(R.string.color_auto) else text(R.string.look_same)
            example(editor, part, value, called, isChosen && !isOff).onTap { use { it.look(part, value) } }
        }
    }

    /** Who has what, if they differ. */
    private fun <T : Any> differing(editor: Editor, part: LookPart<T>, title: Int, name: (T?) -> String) = editor.now(part).let { now -> if (now.size > 1) pages.whoHas(title, now, name).take(1) else emptyList() }

    /** What the boxes do then. */
    private fun titleFor(editor: Editor, part: LookPart<*>) = if (editor.now(part).size > 1) text(R.string.set_all) else null

    /** Then its colours come from that design, not from the layout. */
    private fun hasOwnDesign(editor: Editor, part: LookPart<*>) = part !== LookPart.LETTERS && part !== LookPart.FONT && part !== LookPart.PRESSED && part !== LookPart.BASE && editor.selected.isNotEmpty() && null !in editor.own(LookPart.DESIGN)

    private fun letters(editor: Editor): Side {
        val isHidden = isHidden(editor)
        val typed = editor.now(LookPart.TEXT).keys.singleOrNull()
        val sets = if (editor.hasSigns) listOf(Letters.XBOX, Letters.PLAYSTATION, Letters.NINTENDO) else if (editor.selected.isEmpty() || editor.canWrite) listOf(Letters.XBOX) else emptyList()
        val none = example(editor, LookPart.LETTER_COLOR, Look.NONE, text(R.string.color_none), isHidden).onTap { use { it.look(LookPart.LETTER_COLOR, Look.NONE) } }
        letterTiles.show(listOf(Tiles(titleFor(editor, LookPart.LETTERS), choices(editor, LookPart.LETTERS, sets, isHidden) { if (editor.hasSigns) nameOf(it) else text(R.string.letters_usual) } + none)))
        val size = editor.now(LookPart.LETTER_SIZE).keys.map { it ?: Look.FULL }.distinct().singleOrNull() ?: Look.FULL
        letterSize.show(size - Look.LETTER_SIZES.first, context.getColor(R.color.fill).let { intArrayOf(it, it) }, context.getString(R.string.percent, size))
        letterSize.enable(!isHidden)
        val font = editor.now(LookPart.FONT).keys.singleOrNull()
        val rows = differing(editor, LookPart.LETTERS, R.string.letters, ::nameOf) + listOfNotNull(
            pages.topic(R.string.font, now(editor, LookPart.FONT, ::nameOf), R.drawable.ic_font) { pages.open(Kind.FONT) },
            if (font != null && fonts.isMissing(font)) pages.passingNote("missing", R.string.font_missing) else null,
            if (editor.canWrite) Row("own", text(R.string.letters_own), typed ?: text(R.string.letters_own_detail), R.drawable.ic_rename, end = End.ARROW).onTap { write(editor) } else null,
        )
        return side(editor, R.string.letters, rows + own(editor), LookPart.LETTERS, letterChoices)
    }

    private val fonts = (context.applicationContext as PadoruApp).fonts

    /** The one to delete. */
    private var unwanted: Font? = null

    private fun fontPage(editor: Editor): Side {
        fonts.look()
        val isLayout = editor.selected.isEmpty()
        val now = editor.now(LookPart.FONT).keys.map { it ?: Font.USUAL }.distinct().singleOrNull()
        val isLayouts = !isLayout && editor.own(LookPart.FONT) == setOf(null)
        fun row(font: Font, face: Typeface?, detail: Int? = null) = Row(font, nameOf(font), detail?.let(::text), end = pages.chosen(!isLayouts && now == font), face = face, isName = true,
            buttons = if (font.isInApp || font.file == null) emptyList() else listOf(Row("delete", context.getString(R.string.font_delete_one, font.name), icon = R.drawable.ic_delete).onTap { unwanted = font; pages.open(Kind.DELETE_FONT) }),
        ).onTap { use { it.look(LookPart.FONT, font) } }
        val all = fonts.ofPhone
        val rows = listOfNotNull(
            Row("add", text(R.string.font_add), text(R.string.font_add_detail), R.drawable.ic_add, status = if (asked.isOpening) text(R.string.font_opening) else null).onTap(::chooseFont),
            asked.problem?.let { pages.passingNote("problem", it) },
            if (isLayout) null else Row("layout", text(R.string.look_same), end = pages.chosen(isLayouts)).onTap { use { it.look(LookPart.FONT, null) } },
            row(Font.USUAL, fonts.of(Font.USUAL), R.string.font_usual_detail), row(Font.PHONE, fonts.of(Font.PHONE), R.string.font_phone_detail),
        ) + (if (fonts.added.isEmpty()) emptyList() else listOf(pages.header(R.string.font_added)) + fonts.added.map { row(it.font, it.face) }) +
            pages.header(R.string.font_built_in) + Font.BUILT_IN.map { row(it, fonts.of(it)) } + pages.header(R.string.font_on_phone) + (all?.map { row(it.font, it.face) } ?: listOf(pages.passingNote("looking", R.string.font_looking)))
        return side(editor, R.string.font, rows, LookPart.FONT)
    }

    private fun chooseFont() {
        val at = trying ?: host.editor
        asked.problem = null
        val isThere = host.chooseFont(onStart = { asked.isOpening = true; pages.update() }) { font, wrong ->
            asked.isOpening = false
            if (font == null) asked.problem = wrong
            // Something else may have been opened meanwhile. Then it's only in the list.
            else if (at === (trying ?: host.editor)) use { it.look(LookPart.FONT, font) }
            pages.update()
        }
        if (!isThere) {
            asked.problem = R.string.no_file_window
            pages.update()
        }
    }

    private fun deleteFont(editor: Editor): Side {
        val font = unwanted ?: return fontPage(editor)
        return side(editor, R.string.font_delete, listOf(
            Row("sure", context.getString(R.string.font_delete_sure, font.name), isNote = true, isText = true),
            Row("delete", text(R.string.font_delete), icon = R.drawable.ic_delete).onTap { fonts.delete(font); pages.back() },
            Row("keep", text(R.string.font_keep), icon = R.drawable.ic_font).onTap(pages::back),
        ), LookPart.FONT)
    }

    private fun nameOf(font: Font?) = when (font) {
        null, Font.USUAL -> text(R.string.font_usual)
        Font.PHONE -> text(R.string.font_phone)
        else -> font.name
    }

    private fun write(editor: Editor) {
        val before = editor.now(LookPart.TEXT).keys.singleOrNull() ?: editor.profile.items[editor.selected.single()].look.text
        // It shows while it's typed, and all of it is one step.
        pages.ask(Kind.TEXT, R.string.letters_own, pages::back, { typed -> slide { it.slide(LookPart.TEXT, typed) } }) {
            filters = arrayOf(InputFilter.LengthFilter(ProfileFile.LONGEST_TEXT))
            if (before != null) setText(before)
            selectAll()
        }
    }

    /** What was typed counts, however the page is left. */
    fun typed() = use { it.release() }

    private fun colors(editor: Editor, hue: Hue): Side {
        val part = hue.part
        val now = colorNow(editor, part)
        val isOwn = editor.selected.isEmpty() || editor.own(part) != setOf(null)
        val isAny = isOwn && now != null && now != Look.BLACK && now != Look.WHITE
        val isPicture = isOwn && editor.now(part).keys == setOf(Look.PICTURE)
        val presets = if (hue === fill || hue === outline || hue === letterColor || hue === pressed) Look.PRESETS.takeIf { editor.hasFace }.orEmpty() else emptyList()
        val all = (if (hue.isGround) emptyList() else listOf(Look.NONE)) + presets + Look.BLACK + Look.WHITE
        hue.tiles.show(listOf(Tiles(titleFor(editor, part), choices(editor, part, all) { if (it == Look.NONE && hue === pressed) text(R.string.pressed_same) else nameOf(it) })))
        val isOn = isDrawn(editor, hue)
        if (hue.opacity != null) hue.slider.apply {
            visibility = if (hue.isGround && !isOn) View.GONE else View.VISIBLE
            show(opacityNow(editor, hue) ?: Look.FULL, now, isOn)
        }
        val rows = differing(editor, part, titleOf(editor, hue), ::nameOf) + listOfNotNull(
            Row("any", text(R.string.color_any), icon = R.drawable.ic_look, status = if (isAny) nameOf(now) else null, end = End.ARROW, swatch = if (isAny) now else null).onTap { pages.open(hue.any) },
            if (hue.picture == null) null else Row("picture", text(R.string.picture), text(if (hue.isGround) R.string.picture_ground_detail else R.string.picture_fill_detail), R.drawable.ic_picture, end = End.ARROW, status = if (asked.isOpening) text(R.string.picture_opening) else if (isPicture) text(R.string.picture_chosen) else null).onTap { openPicture(editor, hue) },
            asked.problem?.let { pages.passingNote("problem", it) },
            if (isForSticksToo(editor, hue)) pages.note("inner", R.string.fill_sticks) else null,
            if (hue === around && !editor.isSticks) pages.note("cross", R.string.base_cross) else null,
            if (hue === pressed && editor.controls.any { it.full != null }) pages.note("pulled", R.string.pressed_about) else null,
        )
        return side(editor, titleOf(editor, hue), rows + own(editor) + unreadable(editor), part, hue.choices)
    }

    /** The one that was there before, if any. Otherwise, the user chooses one first. */
    private fun openPicture(editor: Editor, hue: Hue) {
        val part = hue.picture ?: return
        val looks = if (editor.selected.isEmpty()) listOf(editor.profile.look) else editor.selected.map { editor.profile.items[it].look }
        val kept = looks.firstNotNullOfOrNull(hue.kept)
        if (editor.now(part).keys.all { it == null }) {
            if (kept == null) return choosePicture(hue)
            use { it.look(part, kept) }
        }
        pages.open(hue.place!!)
    }

    private fun choosePicture(hue: Hue) {
        val at = trying ?: host.editor
        asked.problem = null
        val isThere = host.choosePicture(hue.isGround, onStart = { asked.isOpening = true; pages.update() }) { id ->
            asked.isOpening = false
            // Something else may have been opened meanwhile.
            if (at !== (trying ?: host.editor)) return@choosePicture
            if (id == null) asked.problem = R.string.picture_failed
            else {
                use { it.look(hue.picture!!, hue.placeOf(it)?.copy(id = id, zoom = 1f, x = 0f, y = 0f) ?: Picture(id, rest = if (hue.isGround) colorNow(it, hue.part) ?: appGround else null)) }
                if (pages.isAt(hue.page)) return@choosePicture pages.open(hue.place!!)
            }
            pages.update()
        }
        if (!isThere) {
            asked.problem = R.string.no_file_window
            pages.update()
        }
    }

    /** What was behind the buttons so far. It stays, even if the app is dark or light later. */
    private val appGround get() = if (Look.blackOrWhite(context.getColor(R.color.background)) == Look.WHITE) Look.BLACK else Look.WHITE

    private fun restOf(hue: Hue, now: Picture) = now.rest ?: if (hue.isGround) Look.BLACK else Look.NONE

    /** What's seen where the picture isn't. */
    private fun rest(editor: Editor, hue: Hue): Side {
        val now = hue.placeOf(editor) ?: return colors(editor, hue)
        val chosen = restOf(hue, now)
        fun color(color: Int) = Row("color $color", nameOf(color), if (color == Look.NONE) text(R.string.color_none_fill_detail) else null, if (color == Look.NONE) R.drawable.ic_none else null, end = pages.chosen(chosen == color), swatch = color.takeIf(Look::isColor))
            .onTap { use { it.look(hue.picture!!, now.copy(rest = color.takeIf(Look::isColor))) } }
        val isAny = chosen != Look.NONE && chosen != Look.BLACK && chosen != Look.WHITE
        return Side(
            text(R.string.picture_rest), listOfNotNull(
                if (hue.isGround) null else color(Look.NONE), color(Look.BLACK), color(Look.WHITE),
                Row("any", text(R.string.color_any), icon = R.drawable.ic_look, status = if (isAny) nameOf(chosen) else null, end = End.ARROW, swatch = if (isAny) chosen else null).onTap { pages.open(hue.anyRest!!) },
            ), previewOf(editor), status = statusIn(editor),
        )
    }

    private fun anyRest(editor: Editor, hue: Hue): Side {
        hue.restPicker.show(hue.placeOf(editor)?.let { restOf(hue, it) }?.takeIf(Look::isColor), null)
        return Side(text(R.string.picture_rest), emptyList(), previewOf(editor), hue.restPicker, status = statusIn(editor))
    }

    /** Which part of the picture is seen. */
    private fun picture(editor: Editor, hue: Hue): Side {
        val part = hue.picture!!
        val now = hue.placeOf(editor) ?: return colors(editor, hue)
        fun way(fit: Fit, name: Int, detail: Int, icon: Int) = Row(fit, text(name), text(detail), icon, end = pages.chosen(now.fit == fit)).onTap { use { it.look(part, now.copy(fit = fit)) } }
        val isCentred = now.zoom == 1f && now.x == 0f && now.y == 0f
        val rows = listOfNotNull(
            if (asked.isOpening) pages.passingNote("opening", R.string.picture_opening) else asked.problem?.let { pages.passingNote("problem", it) },
            pages.note("how", R.string.picture_how),
            way(Fit.FILL, R.string.fit_fill, R.string.fit_fill_detail, R.drawable.ic_fit_fill),
            way(Fit.FIT, R.string.fit_fit, R.string.fit_fit_detail, R.drawable.ic_fit_fit),
            way(Fit.STRETCH, R.string.fit_stretch, R.string.fit_stretch_detail, R.drawable.ic_fit_stretch),
            Row("centre", text(R.string.picture_centre), text(R.string.picture_centre_detail), R.drawable.ic_centre, isDim = isCentred).onTap { if (!isCentred) use { it.look(part, now.copy(zoom = 1f, x = 0f, y = 0f)) } },
            pages.topic(R.string.picture_rest, nameOf(restOf(hue, now)), R.drawable.ic_fill) { pages.open(hue.rest!!) }.let { row -> row.copy(swatch = restOf(hue, now).takeIf(Look::isColor)).also { it.onTap = row.onTap } },
            Row("other", text(R.string.picture_other), icon = R.drawable.ic_picture).onTap { choosePicture(hue) },
            pages.note("copy", R.string.picture_copy),
        ) + own(editor)
        val plain = context.getColor(R.color.text)
        hue.zoom.show((now.zoom * 100).roundToInt() - SMALLEST, intArrayOf(context.getColor(R.color.fill), plain), context.getString(R.string.percent, (now.zoom * 100).roundToInt()))
        hue.placeOpacity.show(opacityNow(editor, hue) ?: Look.FULL, null)
        val items = editor.profile.items
        val which = if (hue.isGround) emptyList() else editor.selected.sorted().ifEmpty { items.indices.toList() }.map { items[it] }.filter { part.isFor(it.action) && part.of(editor.profile.lookOf(it)) != null }
        val area = host.area
        hue.view.show(now, editor.profile, which, if (hue.isGround) Area(area.before + area.width + area.after, area.height) else null, isAround = hue === around)
        // One button is seen in the picture already. For several, all of them are above it.
        return Side(
            text(R.string.picture), rows, previewOf(editor), hue.sliders, status = statusIn(editor), below = hue.view, hasPreview = which.size > 1,
        )
    }

    /** Only for a letter colour that was chosen, as all others fit by themselves. */
    private fun unreadable(editor: Editor): List<Row> {
        if (!editor.hasLetters) return emptyList()
        val isHard = skins(editor).any { (look, skin) ->
            val color = look.letterColor
            color != null && Look.isColor(color) && skin.up.letterEdge == null && Look.contrast(Look.mixed(color, skin.behind, look.letterOpacity), skin.behind) < HARD_TO_READ
        }
        return if (isHard) listOf(pages.passingNote("unreadable", R.string.look_unreadable)) else emptyList()
    }

    private fun any(editor: Editor, hue: Hue): Side {
        hue.picker.show(colorNow(editor, hue.part), opacityNow(editor, hue))
        return side(editor, titleOf(editor, hue), own(editor) + unreadable(editor) + pages.note("try", R.string.color_try), hue.part, hue.picker)
    }

    private fun nameOf(style: Style) = text(
        when (style) {
            Style.OUTLINE -> R.string.style_outline
            Style.SOLID -> R.string.style_solid
            Style.TESTER -> R.string.style_tester
            Style.OUTLINE_XBOX -> R.string.style_outline_xbox
            Style.SOLID_XBOX -> R.string.style_solid_xbox
            Style.XBOX_FILLED -> R.string.style_xbox_filled
            Style.PLAYSTATION -> R.string.style_playstation
            Style.NINTENDO -> R.string.style_nintendo
        },
    )

    private fun nameOf(shape: Shape) = text(
        when (shape) {
            Shape.CIRCLE -> R.string.shape_circle
            Shape.PILL -> R.string.shape_pill
            Shape.TRIGGER -> R.string.shape_trigger
            Shape.SQUARE -> R.string.shape_square
            Shape.RECTANGLE -> R.string.shape_rectangle
        },
    )

    private fun nameOf(letters: Letters?) = text(
        when (letters) {
            Letters.PLAYSTATION -> R.string.letters_playstation
            Letters.NINTENDO -> R.string.letters_nintendo
            Letters.OWN -> R.string.letters_own
            else -> R.string.letters_xbox
        },
    )

    private fun nameOf(color: Int?) = when (color) {
        null -> text(R.string.color_auto)
        Look.NONE -> text(R.string.color_none)
        Look.PICTURE -> text(R.string.picture)
        Look.XBOX -> text(R.string.colors_xbox)
        Look.PLAYSTATION -> text(R.string.colors_playstation)
        Look.NINTENDO -> text(R.string.colors_nintendo)
        else -> context.nameOfColor(color)
    }

    private fun text(id: Int) = context.getString(id)

    private companion object {
        /** For what's only an example, as its tile decides where it is. */
        val ANYWHERE = Place(Anchor.CENTER, 0f, 0f, 1f)

        /** As a contrast, see [Look.contrast]. */
        const val HARD_TO_READ = 2.0

        /** Any size does, as only the proportions count. */
        const val FRAME = 1000f

        // In percent.
        val SMALLEST = (Picture.ZOOMS.start * 100).roundToInt()
        val LARGEST = (Picture.ZOOMS.endInclusive * 100).roundToInt()
    }
}
