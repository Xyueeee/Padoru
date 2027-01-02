package com.padoru.controller

import android.content.Context
import android.text.InputFilter
import android.widget.EditText
import com.padoru.core.Action
import com.padoru.core.Area
import com.padoru.core.Button
import com.padoru.core.Edge
import com.padoru.core.Editor
import com.padoru.core.ExtraKey
import com.padoru.core.GamepadState
import com.padoru.core.Font
import com.padoru.core.LightsStyle
import com.padoru.core.Presets
import com.padoru.core.Member
import com.padoru.core.Profile
import com.padoru.core.Rumble
import com.padoru.core.Run
import com.padoru.core.RumbleStyle
import com.padoru.core.SavedGroups
import com.padoru.core.Start
import com.padoru.core.Steering
import com.padoru.core.Strength
import com.padoru.core.Touched
import com.padoru.core.Turbo
import com.padoru.core.with

/**
 * What the editor asks and offers, all on one [SidePage]. The options are a list of topics with what's chosen now, and each opens
 * a page of its own, so that there's room for more.
 */
class EditorPages(private val context: Context, private val host: Host) {
    interface Host {
        val editor: Editor?
        val area: Area

        /** Whether the layout isn't one of the user's yet. */
        val isNew: Boolean

        /** Changes something, as one step. */
        fun use(what: (Editor) -> Unit)

        /** The same while a slider is moved, until [use] ends it. */
        fun slide(what: (Editor) -> Unit)
        fun save(name: String)
        fun leave()

        /**
         * Lets the user choose a picture, and then calls [onDone] with its id, or with null if it can't be opened. Neither that nor
         * [onStart] is called if they don't choose one. Returns false if this phone can't ask.
         */
        fun choosePicture(isLarge: Boolean, onStart: () -> Unit, onDone: (String?) -> Unit): Boolean

        /** The same for a font. If it can't be used, [onDone] gets what to say about it. */
        fun chooseFont(onStart: () -> Unit, onDone: (Font?, Int) -> Unit): Boolean
    }

    /** @property from Where back leads to. Null for the editor. */
    enum class Kind(val from: Kind? = null) {
        OPTIONS, WORKS_AS(OPTIONS), TRIGGER(OPTIONS), LINEAR(TRIGGER), TURBO(OPTIONS), FEEDBACK(OPTIONS), RENAME(OPTIONS),
        LAYOUT_TURBO(OPTIONS), VIBRATION(OPTIONS), LAYOUT_FEEDBACK(VIBRATION), RUMBLE(VIBRATION), SAVE_GROUP(OPTIONS),
        MACROS(OPTIONS), COMBINATION(MACROS), START(MACROS),
        LOOK(OPTIONS), LETTERS(LOOK), LETTER_COLOR(LOOK), FILL(LOOK), OUTLINE(LOOK), ANY_LETTER_COLOR(LETTER_COLOR), ANY_FILL(FILL), ANY_OUTLINE(OUTLINE),
        TEXT(LETTERS), FONT(LETTERS), DELETE_FONT(FONT), PICTURE(FILL), GROUND(LOOK), ANY_GROUND(GROUND), GROUND_PICTURE(GROUND), SHAPE(LOOK),
        BASE(LOOK), ANY_BASE(BASE), BASE_PICTURE(BASE), BASE_REST(BASE_PICTURE), ANY_BASE_REST(BASE_REST), PRESSED(LOOK), ANY_PRESSED(PRESSED),
        REST(PICTURE), ANY_REST(REST), GROUND_REST(GROUND_PICTURE), ANY_GROUND_REST(GROUND_REST),
        ADD, ADD_BUTTON(ADD), ADD_EXTRA(ADD_BUTTON), ADD_ONE(ADD_BUTTON), ADD_GROUP(ADD), ADD_OWN(ADD), RENAME_OWN(ADD_OWN), DELETE_OWN(ADD_OWN), NAME, LEAVE
    }

    private var kind: Kind? = null
    private val app = context.applicationContext as PadoruApp
    private val vibrate = app.vibrate
    private val groups = app.groups
    private val macros = app.macros
    private val look = LookPage(context, host, this)

    /** What's chosen on the pages with what can be added: actions, or the id of one of [groups]. Each shows its first one if it hasn't got this. */
    private var adding: Any? = null

    /** What the macro pages are about: an extra key, or a combination. Null for a new one. */
    private var starting: Set<Action>? = null

    /** Which buttons are ticked for a combination. */
    private var combined = emptySet<Action>()

    /** What the selected group was just saved as. */
    private var savedAs: String? = null
    private var name: EditText? = null
    val view = SidePage(context, ::back)
    val isOpen get() = view.isOpen

    /** For what's selected, or for the layout if nothing is. */
    fun openOptions() = open(Kind.OPTIONS)

    fun openAdd() = open(Kind.ADD)

    fun openLeave() = open(Kind.LEAVE)

    /** A new layout gets its name first. */
    fun save() {
        val profile = host.editor?.profile ?: return
        if (!host.isNew) return host.save(profile.name)
        ask(Kind.NAME, R.string.layout_name, ::saveNamed) { hint = profile.name }
    }

    /** With the keyboard open, as that's all there is to do. */
    fun ask(kind: Kind, what: Int, onDone: () -> Unit, onChange: (String) -> Unit = {}, start: EditText.() -> Unit) {
        val field = nameField(context, what, onChange, onDone).apply(start)
        name = field
        open(kind)
        field.post {
            field.requestFocus()
            showKeyboard(field)
        }
    }

    private fun saveNamed() {
        hideKeyboard()
        host.save(name?.text?.toString().orEmpty().ifBlank { name?.hint?.toString().orEmpty() })
    }

    private fun askNewName() {
        val editor = host.editor ?: return
        ask(Kind.RENAME, nameOf(editor), ::rename) {
            editor.extra?.let { filters = arrayOf(InputFilter.LengthFilter(ExtraKey.LONGEST)) }
            setText(editor.extra?.name ?: editor.groupName ?: editor.profile.name)
            selectAll()
        }
    }

    private fun saveGroup() {
        val typed = name?.text?.toString().orEmpty()
        val saved = host.editor?.part?.let { groups.save(it, typed) }
        back()
        savedAs = saved?.name
        update()
    }

    private fun renameOwn(group: Profile) {
        groups.rename(group.id, name?.text?.toString().orEmpty())
        back()
    }

    private fun nameOf(editor: Editor) = if (editor.extra != null) R.string.extra_name else if (editor.groupName == null) R.string.layout_name else R.string.group_name

    private fun rename() {
        val typed = name?.text?.toString().orEmpty()
        back()
        host.use { if (it.extra != null) it.renameExtra(typed) else if (it.groupName != null) it.renameGroup(typed) else it.rename(typed) }
    }

    fun back() {
        // A selected extra key has its macro in its own options.
        val from = if (kind == Kind.START && host.editor?.extraStart != null) Kind.OPTIONS else if (kind == Kind.ADD_ONE) look.newFrom else kind?.from ?: return close()
        hideKeyboard()
        name = null
        if (kind == Kind.TEXT) look.typed()
        // A new button has all of its look on one page.
        open(if (look.isTrying && from == Kind.LOOK) Kind.ADD_ONE else from)
    }

    fun close() {
        hideKeyboard()
        kind = null
        name = null
        view.close()
    }

    fun isAt(page: Kind) = kind == page

    /** Goes on where [old] was, in other colours. What's being typed is lost, so that goes back to where it was opened. */
    fun take(old: EditorPages) {
        kind = if (old.name == null) old.kind else old.kind?.from
        adding = old.adding
        starting = old.starting
        combined = old.combined
        savedAs = old.savedAs
        look.take(old.look)
    }

    fun open(new: Kind) {
        look.opening(new)
        kind = new
        savedAs = null
        update()
    }

    /** Call this after every change. */
    fun update() {
        val editor = host.editor ?: return
        val profile = editor.profile
        val side = when (kind ?: return) {
            Kind.OPTIONS -> if (editor.areLightsSelected) status(editor) else Side(titleOf(editor), options(editor), editor.preview, actions = actions(editor), status = statusIn(editor))
            Kind.WORKS_AS -> Side(text(R.string.works_as), steering(editor), editor.preview, status = statusIn(editor))
            Kind.TRIGGER -> Side(text(R.string.trigger_type), triggerTypes(editor), editor.preview, status = statusIn(editor))
            Kind.LINEAR -> Side(text(R.string.linear), directions(editor), editor.preview, status = statusIn(editor))
            Kind.TURBO -> Side(text(R.string.turbo), turbos(editor), editor.preview, status = statusIn(editor), numbers = if (editor.turboNow.size > 1) editor.numbers else emptyList())
            Kind.LAYOUT_TURBO -> Side(text(R.string.turbo), layoutTurbo(editor), profile)
            Kind.FEEDBACK -> Side(text(R.string.feedback), feedback(editor), editor.preview, status = statusIn(editor),
                numbers = if (listOf(editor.pressNow, editor.endNow, editor.feelsTurboNow).any { it.size > 1 }) editor.numbers else emptyList())
            Kind.VIBRATION -> Side(text(R.string.vibration), layoutVibration(profile), profile)
            Kind.LAYOUT_FEEDBACK -> Side(text(R.string.feedback), layoutFeedback(profile.press), profile)
            Kind.RUMBLE -> Side(text(R.string.rumble), rumbles(profile.rumble), profile)
            Kind.ADD_ONE, Kind.SHAPE, Kind.LOOK, Kind.LETTERS, Kind.LETTER_COLOR, Kind.FILL, Kind.OUTLINE, Kind.ANY_LETTER_COLOR, Kind.ANY_FILL, Kind.ANY_OUTLINE,
            Kind.BASE, Kind.ANY_BASE, Kind.BASE_PICTURE, Kind.BASE_REST, Kind.ANY_BASE_REST, Kind.PRESSED, Kind.ANY_PRESSED,
            Kind.TEXT, Kind.FONT, Kind.DELETE_FONT, Kind.PICTURE, Kind.GROUND, Kind.ANY_GROUND, Kind.GROUND_PICTURE,
            Kind.REST, Kind.ANY_REST, Kind.GROUND_REST, Kind.ANY_GROUND_REST -> look.side(kind!!, editor, name)
            Kind.MACROS -> Side(text(R.string.macros), starts(profile), profile)
            Kind.COMBINATION -> Side(text(R.string.combination), combination(profile), profile, actions = listOf(useCombination(profile)), marked = Touched(combined.fold(GamepadState()) { state, it -> state.with(it) }))
            Kind.START -> start(editor) ?: return open(Kind.MACROS)
            Kind.RENAME -> Side(text(nameOf(editor)), listOf(Row("rename", text(R.string.save_name), icon = R.drawable.ic_check).onTap(::rename)), editor.preview, name, status = statusIn(editor))
            Kind.SAVE_GROUP -> Side(text(R.string.save_group), listOf(Row("save", text(R.string.save_group), icon = R.drawable.ic_save).onTap(::saveGroup)), editor.preview, name, status = Shown.NOT)
            Kind.ADD -> if (editor.canAdd) Side(text(R.string.add_title), addable(), profile) else Side(text(R.string.add_title), full(), profile)
            Kind.ADD_BUTTON -> buttonsPage(R.string.add_buttons, BUTTONS, editor, listOf(Row("extra", text(R.string.extra_keys), text(R.string.add_extra), end = End.ARROW).onTap { open(Kind.ADD_EXTRA) }))
            Kind.ADD_EXTRA -> buttonsPage(R.string.extra_keys, EXTRAS, editor)
            Kind.ADD_GROUP -> groupsPage(editor)
            Kind.ADD_OWN -> ownGroups(editor)
            Kind.RENAME_OWN -> ownGroup()?.let { group -> Side(text(R.string.group_name), listOf(Row("rename", text(R.string.save_name), icon = R.drawable.ic_check).onTap { renameOwn(group) }), editor.previewOf(group), name, status = Shown.NOT) } ?: return
            Kind.DELETE_OWN -> ownGroup()?.let { group -> Side(text(R.string.delete_group), deleteOwn(group), editor.previewOf(group), status = Shown.NOT) } ?: return
            Kind.NAME -> Side(text(R.string.name_title), listOf(Row("save", text(R.string.save), icon = R.drawable.ic_save).onTap(::saveNamed)), profile, name)
            Kind.LEAVE -> Side(text(R.string.leave_title), leave(profile), profile)
        }
        view.show(side, host.area)
    }

    /** Only what's selected is in the preview, so that nothing covers it. */
    fun statusIn(editor: Editor) = if (editor.selected.isEmpty() || editor.isAllSelected) Shown.IN_PLACE else Shown.NOT

    private fun titleOf(editor: Editor): String {
        val count = editor.selected.size
        return when {
            count == 0 -> editor.profile.name
            count == 1 -> nameOf(editor.controls[editor.selected.first()].action)
            else -> editor.groupName ?: if (editor.isAllSelected) text(R.string.all_title) else context.getString(R.string.several_title, count)
        }
    }

    private fun actions(editor: Editor): List<Row> {
        if (editor.selected.isEmpty()) return emptyList()
        fun does(name: Int, icon: Int, isDim: Boolean = false, what: (Editor) -> Unit) = Row(name, text(name), icon = icon, isDim = isDim).onTap {
            close()
            host.use(what)
        }
        return listOf(
            does(R.string.duplicate, R.drawable.ic_copy, isDim = editor.selected.size > editor.room) { it.duplicate() },
            does(R.string.delete, R.drawable.ic_delete) { it.remove() },
        )
    }

    fun topic(name: Int, now: String?, icon: Int, open: () -> Unit) = Row(name, text(name), now, icon, end = End.ARROW).onTap(open)

    /** What can be off is a switch, and its choices are only below it while it's on. */
    private fun switch(name: Int, isOn: Boolean, detail: String? = null, icon: Int? = null, change: (Editor) -> Unit) =
        Row(name, text(name), detail, icon, end = if (isOn) End.ON else End.OFF).onTap { host.use(change) }

    private fun options(editor: Editor): List<Row> {
        fun does(name: Int, icon: Int, what: (Editor) -> Unit) = Row(name, text(name), icon = icon).onTap { host.use(what) }
        if (editor.selected.isEmpty()) return listOf(
            topic(R.string.layout_name, editor.profile.name, R.drawable.ic_rename, ::askNewName),
            lookTopic(editor),
        ) + section(R.string.while_playing,
            topic(R.string.turbo, if (editor.profile.hasTurboButton) nameOf(editor.profile.turbo) else null, R.drawable.ic_turbo) { open(Kind.LAYOUT_TURBO) },
            topic(R.string.macros, activeIn(editor.profile), R.drawable.ic_macro) { open(Kind.MACROS) },
            if (vibrate.isThere) topic(R.string.vibration, null, R.drawable.ic_strength_medium) { open(Kind.VIBRATION) } else null,
        ) + section(R.string.editing,
            switch(R.string.snapping, editor.profile.snaps, text(R.string.snapping_detail), R.drawable.ic_snap) { it.snap(!editor.profile.snaps) },
            if (editor.controls.isEmpty()) null else does(R.string.select_all, R.drawable.ic_select_all) { it.selectAll() },
            note("how", R.string.select_note),
        )
        return listOfNotNull(
            editor.extra?.let { topic(R.string.extra_name, it.name, R.drawable.ic_rename, ::askNewName) },
            editor.groupName?.let { topic(R.string.group_name, it, R.drawable.ic_rename, ::askNewName) },
            lookTopic(editor),
        ) + section(R.string.while_playing,
            editor.extraStart?.let { by -> topic(R.string.macro, macroOf(editor.profile.startOf(by)), R.drawable.ic_macro) { openStart(by) } },
            editor.steering?.let { now ->
                val isCross = now == Steering.CROSS
                topic(R.string.works_as, text(if (isCross) R.string.as_dpad else R.string.as_joystick), if (isCross) R.drawable.ic_dpad else R.drawable.ic_joystick) { open(Kind.WORKS_AS) }
            },
            if (editor.isTrigger) editor.full.let { topic(R.string.trigger_type, if (it == null) text(R.string.tactile) else context.getString(R.string.linear_now, text(nameOf(it))), iconOf(it)) { open(Kind.TRIGGER) } } else null,
            if (editor.hasTurbo) topic(R.string.turbo, turboOf(editor), R.drawable.ic_turbo) { open(Kind.TURBO) } else null,
            if (vibrate.isThere && editor.hasPress) topic(R.string.feedback, feedbackOf(editor), iconFor(editor.pressNow.keys.first())) { open(Kind.FEEDBACK) } else null,
        ) + section(R.string.group_title,
            if (editor.canGroup) does(R.string.group, R.drawable.ic_group) { it.group() } else null,
            if (editor.isOneGroup) saveGroupRow(editor) else null,
            if (editor.isOneGroup) does(R.string.ungroup, R.drawable.ic_ungroup) { it.ungroup() } else null,
        )
    }

    /** Nothing at all if none of it is there. */
    private fun section(title: Int, vararg rows: Row?) = rows.filterNotNull().let { if (it.isEmpty()) it else listOf(header(title)) + it }

    /** How many macros can be started, in one line however many there are. */
    private fun activeIn(profile: Profile): String? {
        val all = profile.starts.filter { macros.find(it.macro) != null }
        return if (all.isEmpty()) null else all.count { it.isOn }.let { if (it == 0) text(R.string.macros_off) else context.getString(R.string.macros_active, it) }
    }

    private fun lookTopic(editor: Editor) = topic(R.string.style, look.styleNow(editor), R.drawable.ic_look) { open(Kind.LOOK) }

    private fun nameOf(by: Set<Action>) = context.nameOf(by, host.editor?.profile)

    /** What it starts, in one line. */
    private fun macroOf(start: Start?) = macros.find(start?.macro)?.let { context.getString(R.string.two_values, it.name, text(if (start!!.isOn) nameOf(start.run) else R.string.strength_off).lowercase()) } ?: text(R.string.no_macro)

    private fun nameOf(run: Run) = when (run) {
        Run.ONCE -> R.string.run_once
        Run.WHILE_HELD -> R.string.run_held
        Run.UNTIL_PRESSED_AGAIN -> R.string.run_toggle
    }

    private fun openStart(by: Set<Action>) {
        starting = by
        open(Kind.START)
    }

    private fun openCombination(before: Set<Action>?) {
        starting = before
        combined = before.orEmpty()
        open(Kind.COMBINATION)
    }

    /** Everything in this layout that can start a macro. */
    private fun starts(profile: Profile): List<Row> {
        val there = reachable(profile)
        fun row(by: Set<Action>): Row {
            val missing = by - there
            return Row(by, nameOf(by), macroOf(profile.startOf(by)), status = if (missing.isEmpty()) null else context.getString(R.string.combination_missing, missing.joinToString { nameOf(it) }), end = End.ARROW).onTap { openStart(by) }
        }
        val combinations = profile.starts.filter { it.isCombination }.map { row(it.by) }
        return section(R.string.extra_keys, *profile.extras.keys.map { row(setOf(Action.Extra(it))) }.toTypedArray()) + section(R.string.combinations, *combinations.toTypedArray()) +
            Row("new", text(R.string.new_combination), text(R.string.new_combination_detail), R.drawable.ic_add, end = End.ARROW).onTap { openCombination(null) } +
            listOfNotNull(if (profile.extras.isEmpty()) note("keys", R.string.macros_no_keys) else null)
    }

    private fun combination(profile: Profile): List<Row> {
        val there = reachable(profile)
        return listOf(note("about", R.string.combination_about)) + Action.PRESSED.filter { it in there || it in combined }.map { action ->
            val isIn = action in combined
            val isFull = !isIn && combined.size >= Start.COMBINED.last
            Row(action, nameOf(action), end = chosen(isIn), isDim = isFull).onTap {
                if (isFull) return@onTap
                combined = if (isIn) combined - action else combined + action
                update()
            }
        }
    }

    private fun useCombination(profile: Profile): Row {
        val isTaken = combined != starting && profile.startOf(combined) != null
        val isReady = combined.size in Start.COMBINED && !isTaken
        return Row("use", text(if (isTaken) R.string.combination_taken else R.string.combination_use), icon = R.drawable.ic_check, isDim = !isReady).onTap {
            if (!isReady) return@onTap
            val before = starting
            val now = combined
            before?.let(profile::startOf)?.let { start -> host.use { it.start(start.copy(by = now), before) } }
            openStart(now)
        }
    }

    /** Which macro, and how it runs. */
    private fun start(editor: Editor): Side? {
        val by = starting ?: return null
        val now = editor.profile.startOf(by)
        val isCombination = by.size > 1
        val macro = macros.find(now?.macro)
        // Off keeps it all for later.
        val isOn = macro != null && now!!.isOn
        val switch = if (macro == null) null else switch(R.string.macro_on, isOn, if (isOn) null else context.getString(R.string.macro_kept, macroOf(now!!.copy(isOn = true)))) { it.start(now.copy(isOn = !isOn)) }
        val all = macros.all.map { macro -> Row(macro.id, macro.name, lengthOf(context, macro), end = chosen(now?.macro == macro.id), isName = true).onTap { host.use { it.start(now?.copy(macro = macro.id) ?: Start(by, macro.id)) } } }
        fun way(run: Run, detail: Int) = Row(run, text(nameOf(run)), text(detail), end = chosen(now?.run == run)).onTap { host.use { it.start(now!!.copy(run = run)) } }
        fun moment(isTogether: Boolean, name: Int, detail: Int) = Row("together $isTogether", text(name), text(detail), end = chosen(now?.isTogether == isTogether)).onTap { host.use { it.start(now!!.copy(isTogether = isTogether)) } }
        val rows = listOf(
            listOfNotNull(switch, if (isCombination) topic(R.string.combination_buttons, nameOf(by), R.drawable.ic_buttons) { openCombination(by) } else null),
            if (macro != null && !isOn) emptyList() else if (all.isEmpty()) listOf(Row("nothing", text(R.string.macros_none), isNote = true, isText = true)) else listOf(header(R.string.macro_which)) + all,
            if (!isOn) emptyList() else listOf(
                header(R.string.macro_how), way(Run.ONCE, R.string.run_once_detail), way(Run.WHILE_HELD, R.string.run_held_detail), way(Run.UNTIL_PRESSED_AGAIN, R.string.run_toggle_detail),
            ),
            if (!isOn || !isCombination) emptyList() else listOf(
                header(R.string.combination_when), moment(false, R.string.combination_held, R.string.combination_held_detail), moment(true, R.string.combination_together, R.string.combination_together_detail),
            ),
            listOfNotNull(if (isOn) note("try", R.string.macro_try) else null, if (isOn && isCombination) note("delay", R.string.combination_delay) else null),
        ).flatten()
        val delete = Row("delete", text(R.string.delete_combination), icon = R.drawable.ic_delete).onTap {
            host.use { it.startNot(by) }
            open(Kind.MACROS)
        }
        // All of the layout, as the macro can press anything in it.
        return Side(nameOf(by), rows, editor.profile, actions = if (isCombination) listOf(delete) else emptyList())
    }

    /** It's in every layout, so it's only moved, and drawn in another way. */
    private fun status(editor: Editor) = Side(
        text(R.string.lights_title), listOfNotNull(
            switch(R.string.lights_player, editor.profile.showsPlayer, text(R.string.lights_player_detail), R.drawable.ic_layout) { it.showPlayer(!editor.profile.showsPlayer) },
            when (editor.profile.lightsStyle) {
                LightsStyle.USED -> note("about", R.string.lights_used_about)
                LightsStyle.DOTS -> note("about", R.string.lights_dots_about)
                LightsStyle.DOT, LightsStyle.LABEL -> note("about", R.string.lights_dot_about)
                else -> null
            },
            note("lights", R.string.lights_note),
        ), editor.profile.copy(items = emptyList()), lightsTiles(editor), status = Shown.ALONE,
    )

    private val lightsTiles by lazy { TilesView(context, isForLights = true) }

    private fun lightsTiles(editor: Editor) = lightsTiles.apply {
        val now = editor.profile.lightsStyle
        show(listOf(Tiles(null, LIGHTS.map { (style, name) ->
            Tile(text(name), emptyList(), editor.profile.look, isChosen = style == now || style == LightsStyle.ICONS && now == LightsStyle.UPRIGHT, lights = style, hasNumber = editor.profile.showsPlayer).onTap { host.use { it.lightsStyle(style) } }
        })))
    }

    private fun steering(editor: Editor): List<Row> {
        val now = editor.steering ?: return emptyList()
        fun way(steering: Steering, name: Int, detail: Int, icon: Int) =
            Row(steering, text(name), text(detail), icon, end = chosen(now == steering)).onTap { host.use { it.steer(steering) } }
        return listOf(
            way(Steering.CROSS, R.string.as_dpad, R.string.as_dpad_detail, R.drawable.ic_dpad),
            way(Steering.STICK, R.string.as_joystick, R.string.as_joystick_detail, R.drawable.ic_joystick),
        )
    }

    /** Where a linear trigger is 1. */
    private fun nameOf(full: Edge) = when (full) {
        Edge.TOP -> R.string.full_top
        Edge.BOTTOM -> R.string.full_bottom
        Edge.LEFT -> R.string.full_left
        Edge.RIGHT -> R.string.full_right
    }

    private fun iconOf(full: Edge?) = when (full) {
        null -> R.drawable.ic_tactile
        Edge.TOP -> R.drawable.ic_linear_up
        Edge.BOTTOM -> R.drawable.ic_linear_down
        Edge.LEFT -> R.drawable.ic_linear_left
        Edge.RIGHT -> R.drawable.ic_linear_right
    }

    private fun triggerTypes(editor: Editor): List<Row> {
        val full = editor.full
        return listOf(
            Row("tactile", text(R.string.tactile), text(R.string.tactile_detail), iconOf(null), end = chosen(full == null)).onTap { host.use { it.pull(null) } },
            Row("linear", text(R.string.linear), text(R.string.linear_detail), iconOf(full ?: Edge.TOP), status = full?.let { text(nameOf(it)) }, end = End.ARROW).onTap {
                // It's chosen by opening it, and the page is for how.
                if (full == null) host.use { it.pull(Edge.TOP) }
                open(Kind.LINEAR)
            },
            note("try", R.string.trigger_try),
        )
    }

    /** Both directions for every trigger, whatever its shape, and then the two ends that the chosen one has. */
    private fun directions(editor: Editor): List<Row> {
        val now = editor.full ?: return emptyList()
        fun way(key: Any, name: Int, icon: Int, isChosen: Boolean, full: Edge) = Row(key, text(name), icon = icon, end = chosen(isChosen)).onTap { host.use { it.pull(full) } }
        return listOf(
            header(R.string.linear_direction),
            way("vertical", R.string.vertical, R.drawable.ic_vertical, now.isVertical, if (now.isVertical) now else now.turned),
            way("horizontal", R.string.horizontal, R.drawable.ic_horizontal, !now.isVertical, if (now.isVertical) now.turned else now),
            header(R.string.linear_full),
        ) + Edge.entries.filter { it.isVertical == now.isVertical }.map { way(it, nameOf(it), iconOf(it), now == it, it) }
    }

    fun chosen(isChosen: Boolean) = if (isChosen) End.CHOSEN else End.NOT_CHOSEN

    /** How fast turbo is, or null for as fast as the layout says. */
    private fun nameOf(rate: Int?) = when (rate) {
        null -> text(R.string.as_default)
        Turbo.OFF -> text(R.string.strength_off)
        else -> context.getString(R.string.turbo_rate, rate)
    }

    private fun rate(rate: Int?, isNow: Boolean, detail: String? = null, choose: (Editor) -> Unit) = Row("rate $rate", nameOf(rate), detail, end = chosen(isNow)).onTap { host.use(choose) }

    /** How fast, and whether that's the layout's. */
    private fun turboOf(editor: Editor): String {
        val now = editor.turboNow
        val rate = now.keys.first() ?: Turbo.OFF
        return if (now.size > 1) differing(now, null, R.string.different_speeds) else if (editor.turbo == setOf(null)) byDefault(nameOf(rate)) else nameOf(rate)
    }

    /** In one line, for the row that opens the page. */
    private fun <T> differing(now: Map<T, List<Member>>, off: T, kinds: Int): String {
        val all = now.values.sumOf { it.size }
        return if (off in now) context.getString(R.string.on_for, all - now.getValue(off).size, all) else text(kinds)
    }

    /** Like the switch they'd have if they didn't differ, but with who has what. Below it is what all of them can get. */
    fun <T> whoHas(title: Int, now: Map<T, List<Member>>, name: (T) -> String) = listOf(
        Row("$title who", text(title), list(now, name)),
        header(R.string.set_all, "$title all"),
    )

    private fun <T> list(now: Map<T, List<Member>>, name: (T) -> String) =
        now.entries.joinToString("\n") { (what, who) -> context.getString(R.string.who_has, name(what), who.joinToString(transform = ::nameOf)) }

    /** With the number that it has in the preview too. */
    fun nameOf(member: Member) = nameOf(member.action).let { if (member.number == null) it else context.getString(R.string.numbered, it, member.number) }

    private fun byDefault(value: String) = context.getString(R.string.two_values, text(R.string.as_default), value.lowercase())

    /** What Default comes to, below it. */
    private fun defaultTurbo(layout: Profile) = if (!layout.hasTurboButton) text(R.string.turbo_no_button) else if (layout.turbo == Turbo.OFF) text(R.string.off_in_layout) else nameOf(layout.turbo)

    /** Below the choices of something that's on, if it isn't what the layout says. Not while buttons differ, as it may only be true for some. */
    fun ownNote(isOwn: Boolean, text: Int = R.string.overrides_layout) = listOfNotNull(if (isOwn) passingNote("own", text) else null)

    private fun turbos(editor: Editor): List<Row> {
        val layout = editor.profile
        val own = editor.turbo
        val now = editor.turboNow
        val isMixed = now.size > 1
        val isOn = editor.isTurboOn
        val always = editor.alwaysTurboNow
        val first = if (isMixed) whoHas(R.string.turbo, now) { nameOf(it ?: Turbo.OFF) }
        else listOf(switch(R.string.turbo, isOn) { it.switchTurbo(!isOn) })
        if (!isOn) return first
        // While all are equally fast, that's ticked, even if it's the layout's speed for some and their own for others.
        fun isChosen(rate: Int?) = !isMixed && if (own.size > 1) now.keys.single() == rate else own.single() == rate
        return first + rate(null, isChosen(null), defaultTurbo(layout)) { it.turbo(null) } +
            (if (isMixed) listOf(Turbo.OFF) else emptyList()).plus(SPEEDS).map { rate -> rate(rate, isChosen(rate)) { it.turbo(rate) } } +
            (if (layout.hasTurboButton && always.isNotEmpty()) listOf(onOrOff(R.string.always_turbo, R.string.always_turbo_detail, always) { alwaysTurbo(it) }) else emptyList()) +
            ownNote(!isMixed && always.isNotEmpty()) + (if (layout.hasTurboButton && (null in own || false in always)) passingNote("about", R.string.turbo_about_button) else note("about", R.string.turbo_about)) + note("rules", R.string.turbo_rules)
    }

    /** How it looks stays, as buttons can have their own turbo. */
    private fun layoutTurbo(editor: Editor): List<Row> {
        val profile = editor.profile
        val shown = switch(R.string.turbo_shown, profile.blinks, text(R.string.turbo_shown_detail), R.drawable.ic_blink) { it.blink(!profile.blinks) }
        if (!profile.hasTurboButton) return listOf(
            Row("button", text(R.string.turbo_add), text(R.string.turbo_add_detail), R.drawable.ic_add, end = End.ARROW, isDim = !editor.canAdd).onTap { if (editor.canAdd) look.start(Action.Turbo, editor) },
            shown, note("each", R.string.turbo_each),
        )
        val isOn = profile.turbo != Turbo.OFF
        return listOf(switch(R.string.turbo, isOn, icon = R.drawable.ic_turbo) { it.layoutTurbo(if (isOn) Turbo.OFF else Turbo.USUAL_RATE) }) +
            (if (isOn) SPEEDS.map { rate -> rate(rate, profile.turbo == rate) { it.layoutTurbo(rate) } } else emptyList()) +
            shown + note("about", R.string.layout_turbo_about) + note("rules", R.string.turbo_rules)
    }

    /** One word if there's only one strength, and both for a trigger whose end feels different. */
    private fun feedbackOf(editor: Editor): String {
        val press = editor.pressNow
        if (press.size > 1) return differing(press, Strength.OFF, R.string.different_strengths)
        if (editor.endNow.size > 1) return text(R.string.different_strengths)
        val felt = (press.keys + editor.endNow.keys).toList()
        if ((editor.press + editor.end).all { it == null }) return byDefault(text(nameOf(felt.single())))
        return if (felt.size == 1) text(nameOf(felt.single())) else both(nameOf(felt[0]), nameOf(felt[1]))
    }

    private fun both(first: Int, second: Int) = context.getString(R.string.two_values, text(first), text(second).lowercase())

    private fun nameOf(strength: Strength) = when (strength) {
        Strength.OFF -> R.string.strength_off
        Strength.LIGHT -> R.string.strength_light
        Strength.MEDIUM -> R.string.strength_medium
        Strength.STRONG -> R.string.strength_strong
    }

    private fun iconFor(strength: Strength) = when (strength) {
        Strength.OFF -> R.drawable.ic_vibration_off
        Strength.LIGHT -> R.drawable.ic_strength_light
        Strength.STRONG -> R.drawable.ic_strength_strong
        Strength.MEDIUM -> R.drawable.ic_strength_medium
    }

    private fun feedback(editor: Editor): List<Row> = listOf(
        feelings(R.string.feel_press, editor.press, editor.pressNow, editor.isPressOn, editor.profile.press, { switchPress(it) }) { feelPress(it) },
        if (editor.hasEnd) feelings(R.string.feel_end, editor.end, editor.endNow, editor.isEndOn, editor.profile.press, { switchEnd(it) }) { feelEnd(it) } else emptyList(),
        // Without a strength there's nothing that it could repeat.
        if (editor.hasTurbo && isFelt(editor.pressNow)) listOf(onOrOff(R.string.feel_turbo, R.string.feel_turbo_detail, editor.feelsTurboNow) { feelTurbo(it) }) else emptyList(),
        ownNote(editor.pressNow.size == 1 && editor.endNow.size <= 1 && (editor.press + editor.end).any { it != null && it != Strength.OFF }),
        if (isFelt(editor.pressNow) || isFelt(editor.endNow)) listOf(note("try", R.string.feel_try)) else emptyList(),
    ).flatten()

    private fun isFelt(now: Map<Strength, List<Member>>) = now.keys.any { it != Strength.OFF }

    /** One moment of what's selected: whether it's felt, and how. */
    private fun feelings(moment: Int, own: Set<Strength?>, now: Map<Strength, List<Member>>, isOn: Boolean, default: Strength, turn: Editor.(Boolean) -> Unit, choose: Editor.(Strength?) -> Unit): List<Row> {
        val isMixed = now.size > 1
        val first = if (isMixed) whoHas(moment, now) { text(nameOf(it)) } else listOf(
            switch(moment, isOn) {
                it.turn(!isOn)
                if (!isOn) vibrate.press(if (default == Strength.OFF) Strength.MEDIUM else default)
            },
        )
        if (!isOn) return first
        // As with turbo: what's equal is ticked, whoever decided it.
        fun isChosen(strength: Strength?) = !isMixed && if (own.size > 1) now.keys.single() == strength else own.single() == strength
        return first + feeling(moment to null, text(R.string.as_default), default, isChosen(null), text(if (default == Strength.OFF) R.string.off_in_layout else nameOf(default))) { it.choose(null) } +
            (if (isMixed) listOf(Strength.OFF) else emptyList()).plus(STRENGTHS).map { strength -> feeling(moment to strength, text(nameOf(strength)), strength, isChosen(strength)) { it.choose(strength) } }
    }

    /** Always a switch, as there's only on and off. If they differ, it says who has what, and turns it on for all. */
    private fun onOrOff(title: Int, detail: Int, now: Map<Boolean, List<Member>>, change: Editor.(Boolean) -> Unit): Row {
        val isOn = false !in now
        return switch(title, isOn, if (now.size == 1) text(detail) else list(now) { text(if (it) R.string.strength_on else R.string.strength_off) }) { it.change(!isOn) }
    }

    /** It's felt when it's chosen. */
    private fun feeling(key: Any, name: String, strength: Strength, isNow: Boolean, detail: String? = null, choose: (Editor) -> Unit) = Row(key, name, detail, iconFor(strength), end = chosen(isNow)).onTap {
        host.use(choose)
        vibrate.press(strength)
    }

    private fun layoutVibration(profile: Profile) = listOf(
        topic(R.string.feedback, text(nameOf(profile.press)), iconFor(profile.press)) { open(Kind.LAYOUT_FEEDBACK) },
        topic(R.string.rumble, nameOf(profile.rumble), iconOf(profile.rumble.style)) { open(Kind.RUMBLE) },
    )

    private fun layoutFeedback(now: Strength): List<Row> {
        val isOn = now != Strength.OFF
        val switch = switch(R.string.feedback, isOn, text(R.string.feedback_detail)) {
            it.layoutPress(if (isOn) Strength.OFF else Strength.MEDIUM)
            if (!isOn) vibrate.press(Strength.MEDIUM)
        }
        return listOf(switch) + (if (isOn) STRENGTHS.map { strength -> feeling(strength, text(nameOf(strength)), strength, now == strength) { it.layoutPress(strength) } } else emptyList()) +
            note("about", R.string.layout_feedback_about) + listOfNotNull(if (isOn) note("try", R.string.feel_try) else null)
    }

    private fun nameOf(style: RumbleStyle) = when (style) {
        RumbleStyle.OFF -> R.string.strength_off
        RumbleStyle.FOLLOW -> R.string.rumble_follow
        RumbleStyle.PULSES -> R.string.rumble_pulses
        RumbleStyle.BUMPS -> R.string.rumble_bumps
    }

    private fun nameOf(rumble: Rumble) =
        if (rumble.style == RumbleStyle.OFF || !vibrate.hasStrength) text(nameOf(rumble.style)) else both(nameOf(rumble.style), nameOf(rumble.strength))

    private fun iconOf(style: RumbleStyle) = when (style) {
        RumbleStyle.OFF -> R.drawable.ic_vibration_off
        RumbleStyle.FOLLOW -> R.drawable.ic_rumble_follow
        RumbleStyle.PULSES -> R.drawable.ic_rumble_pulses
        RumbleStyle.BUMPS -> R.drawable.ic_rumble_bump
    }

    /** What the phone makes of the game's rumble, and how strong. Each is felt when it's chosen. */
    private fun rumbles(now: Rumble): List<Row> {
        fun use(rumble: Rumble) {
            host.use { it.rumble(rumble) }
            vibrate.tryOut(rumble)
        }
        fun way(style: RumbleStyle, detail: Int) = Row(style, text(nameOf(style)), text(detail), iconOf(style), end = chosen(style == now.style)).onTap { use(now.copy(style = style)) }
        val isOn = now.style != RumbleStyle.OFF
        val switch = switch(R.string.rumble, isOn, text(R.string.rumble_note)) { use(now.copy(style = if (isOn) RumbleStyle.OFF else RumbleStyle.FOLLOW)) }
        if (!isOn) return listOf(switch)
        val styles = listOf(
            way(RumbleStyle.FOLLOW, R.string.rumble_follow_detail),
            way(RumbleStyle.PULSES, R.string.rumble_pulses_detail),
            way(RumbleStyle.BUMPS, R.string.rumble_bumps_detail),
        )
        val strengths = if (!vibrate.hasStrength) emptyList() else listOf(header(R.string.rumble_strength)) +
            STRENGTHS.map { Row(it, text(nameOf(it)), icon = iconFor(it), end = chosen(it == now.strength)).onTap { use(now.copy(strength = it)) } }
        return listOf(switch) + styles + strengths
    }

    private fun full() = listOf(Row("full", context.getString(R.string.add_full, Editor.MOST), isNote = true, isText = true))

    private fun leave(profile: Profile) = listOf(
        Row("lost", context.getString(if (host.isNew) R.string.leave_new else R.string.leave_changed, profile.name), isNote = true, isText = true),
        Row("save", text(R.string.save), icon = R.drawable.ic_save).onTap(::save),
        Row("leave", text(R.string.leave_sure), icon = R.drawable.ic_delete).onTap(host::leave),
        Row("stay", text(R.string.leave_not), icon = R.drawable.ic_layout).onTap(::close),
    )

    private fun addable() = listOf(
        Row("buttons", text(R.string.add_buttons), text(R.string.add_buttons_detail), R.drawable.ic_buttons, end = End.ARROW).onTap { open(Kind.ADD_BUTTON) },
        Row("groups", text(R.string.add_groups), text(R.string.add_groups_detail), R.drawable.ic_group, end = End.ARROW).onTap { open(Kind.ADD_GROUP) },
        Row("own", text(R.string.add_own), text(R.string.add_own_detail), R.drawable.ic_save, end = End.ARROW).onTap { open(Kind.ADD_OWN) },
    )

    /** Choosing one only shows it. */
    private fun choice(key: Any, name: String, detail: String?, isChosen: Boolean, isName: Boolean = false) = Row(key, name, detail, end = chosen(isChosen), isName = isName).onTap {
        adding = key
        update()
    }

    /** Each opens a page with its shapes and styles. */
    private fun buttonsPage(title: Int, all: List<Action>, editor: Editor, more: List<Row> = emptyList()) =
        Side(text(title), all.map { action -> Row(action, nameOf(action), detailOf(listOf(action)), end = End.ARROW).onTap { look.start(action, editor) } } + more, editor.profile)

    private fun groupsPage(editor: Editor): Side {
        val now = Presets.GROUPS.find { it == adding } ?: Presets.GROUPS.first()
        return Side(
            text(R.string.add_groups), Presets.GROUPS.map { choice(it, nameOf(it), detailOf(it), it == now) }, editor.previewOf(now),
            actions = listOf(add(nameOf(now), now.size, editor) { it.add(now) }), status = Shown.NOT,
        )
    }

    fun add(name: String, size: Int, editor: Editor, what: (Editor) -> Unit): Row {
        val hasRoom = size <= editor.room
        return Row("add", context.getString(R.string.add_these, name), icon = R.drawable.ic_add, isDim = !hasRoom).onTap {
            if (!hasRoom) return@onTap
            close()
            host.use(what)
        }
    }

    /** The one of [groups] that's chosen. */
    private fun ownGroup() = groups.find(adding as? String) ?: groups.all.firstOrNull()

    private fun ownGroups(editor: Editor): Side {
        val now = ownGroup() ?: return Side(text(R.string.add_own), listOf(Row("none", text(R.string.add_own_none), isNote = true, isText = true)), editor.profile)
        val tools = listOf(
            Row("rename", text(R.string.rename_group), icon = R.drawable.ic_rename).onTap { ask(Kind.RENAME_OWN, R.string.group_name, { renameOwn(now) }) { setText(now.name); selectAll() } },
            Row("delete", text(R.string.delete_group), icon = R.drawable.ic_delete).onTap { open(Kind.DELETE_OWN) },
            add(now.name, now.items.size, editor) { it.add(now) },
        )
        val rows = groups.all.map { group -> choice(group.id, group.name, group.items.map { it.action }.distinct().joinToString { nameOf(it) }, group.id == now.id, isName = true) }
        return Side(text(R.string.add_own), rows, editor.previewOf(now), actions = tools, status = Shown.NOT)
    }

    private fun deleteOwn(group: Profile) = listOf(
        Row("sure", context.getString(R.string.delete_group_sure, group.name), isNote = true, isText = true),
        Row("delete", text(R.string.delete_group), icon = R.drawable.ic_delete).onTap {
            groups.delete(group.id)
            back()
        },
        Row("keep", text(R.string.delete_group_not), icon = R.drawable.ic_group).onTap(::back),
    )

    private fun saveGroupRow(editor: Editor): Row {
        val detail = if (groups.canAdd || savedAs != null) text(R.string.save_group_detail) else context.getString(R.string.save_group_full, SavedGroups.MOST)
        return Row("save group", text(R.string.save_group), detail, R.drawable.ic_save, isDim = !groups.canAdd, status = savedAs?.let { context.getString(R.string.save_group_done, it) }, end = if (groups.canAdd) End.ARROW else End.NONE).onTap {
            if (groups.canAdd) ask(Kind.SAVE_GROUP, R.string.group_name, ::saveGroup) { setText(editor.groupName); selectAll() }
        }
    }

    private fun nameOf(actions: List<Action>) = Presets.nameOf(actions) ?: nameOf(actions.single())

    /** For names that not everyone knows. */
    private fun detailOf(actions: List<Action>) = if (actions.size > 1) actions.joinToString { nameOf(it) } else when (val action = actions.single()) {
        Action.Turbo -> R.string.add_turbo
        is Action.Trigger -> if (action.left) R.string.add_lt else R.string.add_rt
        is Action.Press -> when (action.button) {
            Button.LB -> R.string.add_lb
            Button.RB -> R.string.add_rb
            Button.LS -> R.string.add_ls
            Button.RS -> R.string.add_rs
            else -> null
        }
        else -> null
    }?.let(::text)

    private fun nameOf(action: Action) = context.nameOf(action, host.editor?.profile)

    fun note(key: String, text: Int) = Row(key, text(text), isNote = true)

    /** What the rows below it have in common. */
    fun header(title: Int, key: Any = "header $title") = Row(key, text(title), isHeader = true)

    fun passingNote(key: String, text: Int) = note(key, text).copy(isPassing = true)

    private fun text(id: Int) = context.getString(id)

    private fun hideKeyboard() {
        name?.let(::hideKeyboard)
    }

    private companion object {
        val LIGHTS = listOf(
            LightsStyle.ICONS to R.string.lights_icons, LightsStyle.USED to R.string.lights_used, LightsStyle.LABEL to R.string.lights_label,
            LightsStyle.DOTS to R.string.lights_dots, LightsStyle.DOT to R.string.lights_dot,
        )

        /** How fast turbo can be. */
        val SPEEDS = listOf(5, 8, Turbo.USUAL_RATE, 12, 15)

        val STRENGTHS = Strength.entries - Strength.OFF

        // What can be added, in the order of the lists.
        val BUTTONS: List<Action> = Action.OFTEN + listOf(Button.BACK, Button.GUIDE, Button.START).map { Action.Press(it) } +
            listOf(Action.DirectionPad) + Action.ARROWS + Action.Stick(left = true) + Action.Stick(left = false) + Action.Turbo
        val EXTRAS: List<Action> = (1..ExtraKey.MOST).map { Action.Extra(it) }
    }
}
