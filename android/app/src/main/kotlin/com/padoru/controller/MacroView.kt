package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.padoru.core.Action
import com.padoru.core.Area
import com.padoru.core.Block
import com.padoru.core.Macro
import com.padoru.core.MacroEditor
import com.padoru.core.MacroRecorder
import com.padoru.core.Macros
import com.padoru.core.Profile
import com.padoru.core.Step
import com.padoru.core.Touched
import com.padoru.core.blocksOf
import kotlin.math.roundToInt

/**
 * One macro: its blocks on the left, and on the right the layout with the same over time below it. As in the
 * layout editor, changes only count once they're saved.
 */
@SuppressLint("ViewConstructor")
class MacroView(context: Context, private val macros: Macros, private val screen: Screen) : FrameLayout(context) {
    interface Screen {
        /** The one that the macro is recorded and shown on. */
        val profile: Profile

        /** One was saved or deleted. */
        fun changed()
        fun leave()
    }

    /** @property from Where back leads to. Null for the menu. */
    private enum class Kind(val from: Kind? = null) { BLOCKS, OPTIONS(BLOCKS), NAME(OPTIONS), DELETE(OPTIONS), BLOCK(BLOCKS), ADD(BLOCKS), NEW_BUTTON(ADD), RELEASE(ADD), BUTTON(BLOCK), MOVEMENT(BLOCK), NEW_NAME(BLOCKS), LEAVE(BLOCKS) }

    private var kind: Kind? = null
    private var editor: MacroEditor? = null
    private var name: EditText? = null

    /** What's made of the button that's picked for a new block. */
    private var making: (Action) -> Block = MacroEditor::hold

    /** The block that was open last, to come back to it in the list. */
    private var last: Int? = null

    /** Whether a recording takes the place of everything. */
    private var isReplacing = false
    private val page = SidePage(context, ::back)
    private val record = RecordView(context, ::recorded)
    private val timeline = TimelineView(context, { page.mark(editor?.macro?.touchedAt(it) ?: Touched()) }, ::update, ::find)
    private val holds = number(R.string.block_held, R.string.in_seconds, 0.05f, 2) { s, it -> it.lasts(s.toMs()) }
    private val waits = number(R.string.block_waits, R.string.in_seconds, 0.05f, 2) { s, it -> it.lasts(s.toMs()) }
    private val which = number(R.string.position, null, 1f, 0) { at, it -> it.pointAt = (at.roundToInt() - 1).coerceIn(it.points.indices) }
    private val after = number(R.string.position_at, R.string.position_at_detail, 0.05f, 2) { s, it -> it.point?.let { now -> it.point(now.copy(atMs = s.toMs())) } }
    private val across = number(R.string.position_x, R.string.position_x_detail, 0.1f, 2) { x, it -> it.point?.let { now -> it.point(now.copy(x = x)) } }
    private val along = number(R.string.position_y, R.string.position_y_detail, 0.1f, 2) { y, it -> it.point?.let { now -> it.point(now.copy(y = -y)) } }
    private val pulled = number(R.string.position_pull, R.string.position_pull_detail, 0.1f, 2) { x, it -> it.point?.let { now -> it.point(now.copy(x = x)) } }
    private val places = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        for (view in listOf(which, after, across, along, pulled)) addView(view)
    }
    private val drag = PointView(context, { x, y -> use { it.point?.let { now -> it.point(now.copy(x = x, y = y), isDragged = true) } } }) { editor?.release() }

    init {
        addView(page)
        addView(record)
        visibility = GONE
    }

    val isOpen get() = editor != null

    /** The one that's being changed. */
    val macro get() = editor?.macro
    private val saved get() = macro?.let { macros.find(it.id) }
    private val isChanged get() = macro != saved && (saved != null || macro?.blocks.orEmpty().isNotEmpty())

    /** With what wasn't saved of it. Null for a new one. */
    fun open(id: String?) {
        val saved = id?.let(macros::find)
        val draft = id?.let(macros::draftOf)
        editor = MacroEditor(saved ?: draft ?: macros.new(context.getString(R.string.macro_first)) ?: return).apply {
            if (draft == null) return@apply
            rename(draft.name)
            replace(draft.blocks)
        }
        visibility = VISIBLE
        last = null
        timeline.reset()
        show(Kind.BLOCKS)
    }

    /** Goes on where [old] was. For when the app becomes dark or light. Its name is asked again, and a recording is over. */
    fun take(old: MacroView) {
        editor = old.editor ?: return
        kind = if (old.name == null) old.kind else old.kind?.from
        making = old.making
        last = old.last
        update()
    }

    fun close() {
        hideKeyboard()
        record.close()
        timeline.pause()
        page.close()
        editor = null
        kind = null
        visibility = GONE
    }

    fun back() {
        if (record.isOpen) return recorded(null)
        val from = kind?.from
        if (from == null) if (isChanged) show(Kind.LEAVE) else leave() else show(if (kind == Kind.ADD && editor?.block != null) Kind.BLOCK else from)
    }

    private fun leave() {
        close()
        screen.leave()
    }

    /** A new one gets its name first. */
    private fun save() {
        if (saved == null) ask(Kind.NEW_NAME, ::saveNamed) { hint = macro?.name } else saveAs(macro?.name.orEmpty())
    }

    private fun saveNamed() = saveAs(name?.text?.toString().orEmpty())

    private fun saveAs(name: String) {
        macros.save(macro ?: return, name)
        screen.changed()
        leave()
    }

    /** The preview needs to know how large the screen is. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post(::update)
    }

    /** For when the app loses the screen mid-press. */
    fun letGo() {
        record.letGo()
        timeline.pause()
        update()
    }

    private fun show(new: Kind) {
        hideKeyboard()
        timeline.pause()
        last = editor?.selected ?: last
        kind = new
        update()
    }

    /** A bar was tapped. That only shows which block it is, unless the page of a block is open. */
    private fun find(block: Int) {
        editor?.select(block)
        if (kind == Kind.BLOCK) return show(Kind.BLOCK)
        show(Kind.BLOCKS)
        page.reveal(block)
    }

    private fun startRecording(replaces: Boolean) {
        val editor = editor ?: return
        timeline.pause()
        isReplacing = replaces
        page.visibility = GONE
        record.open(screen.profile, if (replaces) MacroRecorder() else MacroRecorder(editor.roomMs, editor.room))
    }

    private fun recorded(steps: List<Step>?) {
        record.close()
        page.visibility = VISIBLE
        if (steps.isNullOrEmpty()) return update()
        kind = Kind.BLOCKS
        use {
            if (isReplacing) it.replace(blocksOf(steps)) else it.add(blocksOf(steps))
            if (it.limit == null) return@use
            // It ended by itself, so the list opens at the end, which says why.
            it.select(null)
            last = it.macro.blocks.size
        }
        show(Kind.BLOCKS)
    }

    /** Changes something, and keeps it in case the app is closed. */
    private fun use(what: (MacroEditor) -> Unit) {
        val editor = editor ?: return
        val before = editor.macro
        what(editor)
        val now = editor.macro
        if (now != before) {
            timeline.pause()
            macros.keep(now)
        }
        update()
    }

    private fun update() {
        val editor = editor ?: return
        val macro = editor.macro
        val undo = Row("undo", text(R.string.undo), icon = R.drawable.ic_undo, isDim = !editor.canUndo).onTap {
            if (kind != Kind.BLOCKS) kind = Kind.BLOCKS
            use { it.undo() }
        }
        timeline.show(macro, editor.selected)
        fun side(title: String, rows: List<Row>, actions: List<Row> = emptyList(), above: View? = null, startsAt: Int? = null) =
            Side(title, rows, screen.profile, above, actions, Shown.NOT, isTrial = false, runs = if (macro.blocks.isEmpty()) emptyList() else listOf(playing(), tool(R.string.stop_macro, R.drawable.ic_stop, what = timeline::stop)), below = if (macro.blocks.isEmpty()) null else timeline, marked = macro.touchedAt(timeline.atMs), startsAt = startsAt, belowShare = if (macro.steps.distinctBy { it.control }.size > FEW) 2f else 1f)
        val side = when (kind ?: return) {
            Kind.BLOCKS -> if (macro.blocks.isEmpty()) side(if (saved == null) text(R.string.new_macro) else macro.name, first(), if (editor.canUndo) listOf(undo) else emptyList()) else side(macro.name, blocks(editor), listOf(undo, tool(R.string.options, R.drawable.ic_options) { show(Kind.OPTIONS) }, tool(R.string.save_macro, R.drawable.ic_save, isDim = !isChanged) { if (isChanged) save() }), startsAt = editor.selected ?: last)
            Kind.NEW_NAME -> side(text(R.string.name_macro), listOf(Row("save", text(R.string.save_macro), icon = R.drawable.ic_save).onTap(::saveNamed)), above = name)
            Kind.LEAVE -> side(text(R.string.leave_title), leaving(macro))
            Kind.OPTIONS -> side(text(R.string.options), options(macro))
            Kind.NAME -> side(text(R.string.macro_name), listOf(Row("rename", text(R.string.save_name), icon = R.drawable.ic_check).onTap(::rename)), above = name)
            Kind.DELETE -> side(text(R.string.delete_macro), delete(macro))
            Kind.ADD -> side(text(R.string.add_block), addable(editor))
            Kind.RELEASE -> side(text(R.string.add_release), releasable(editor))
            Kind.NEW_BUTTON -> side(text(R.string.block_button), controls(null) { control -> use { it.add(making(control)) }; show(Kind.BLOCK) })
            Kind.BLOCK -> {
                val block = editor.block ?: return show(Kind.BLOCKS)
                holds.show(block.ms / 1000f)
                waits.show(block.ms / 1000f)
                fun move(name: Int, icon: Int, by: Int) = tool(name, icon, isDim = !editor.canMove(by)) { use { it.move(by) } }
                val actions = listOf(undo, move(R.string.move_up, R.drawable.ic_up, -1), move(R.string.move_down, R.drawable.ic_down, 1), tool(R.string.delete_block, R.drawable.ic_delete) { use { it.remove() }; show(Kind.BLOCKS) })
                side(text(titleOf(block)), one(editor, block), actions, if (block is Block.Hold) holds else if (block is Block.Wait) waits else null)
            }
            Kind.BUTTON -> side(text(R.string.block_button), controls((editor.block as? Block.Controlling)?.control) { control -> use { it.use(control) }; show(Kind.BLOCK) })
            Kind.MOVEMENT -> movement(editor, undo) ?: return show(Kind.BLOCK)
        }
        page.show(side, Area(rootView.width.coerceAtLeast(1).toFloat(), rootView.height.coerceAtLeast(1).toFloat()))
    }

    private fun playing() =
        if (timeline.isPlaying) tool(R.string.pause_macro, R.drawable.ic_pause, what = timeline::pause)
        else tool(R.string.play_macro, R.drawable.ic_play, what = timeline::play)

    private fun first() = listOf(
        Row("record", text(R.string.record), context.getString(R.string.record_detail, screen.profile.name, Macro.LONGEST_MS / 1000), R.drawable.ic_record, end = End.ARROW).onTap { startRecording(replaces = true) },
        Row("blocks", text(R.string.by_hand), text(R.string.by_hand_detail), R.drawable.ic_add, end = End.ARROW).onTap { show(Kind.ADD) },
    )

    private fun nameOf(block: Block) = when (block) {
        is Block.Hold -> context.getString(R.string.block_hold, nameOf(block.control))
        is Block.Press -> context.getString(R.string.block_press, nameOf(block.control))
        is Block.Release -> context.getString(R.string.block_release, nameOf(block.control))
        is Block.Wait -> text(R.string.block_wait)
    }

    /** Without the button, which is the first thing on its page. */
    private fun titleOf(block: Block) = when (block) {
        is Block.Hold -> R.string.block_hold_title
        is Block.Press -> R.string.block_press_title
        is Block.Release -> R.string.block_release_title
        is Block.Wait -> R.string.block_wait
    }

    private fun iconOf(block: Block) = when (block) {
        is Block.Hold -> R.drawable.ic_hold
        is Block.Press -> R.drawable.ic_press
        is Block.Release -> R.drawable.ic_release
        is Block.Wait -> R.drawable.ic_wait
    }

    private fun blocks(editor: MacroEditor): List<Row> {
        val macro = editor.macro
        val missing = macro.steps.map { it.control }.distinct().filter { it !in reachable(screen.profile) }
        return macro.blocks.mapIndexed { i, block ->
            Row(i, nameOf(block), if (block.ms > 0) context.getString(R.string.time, seconds(block.ms)) else null, iconOf(block), status = editor.problemOf(i)?.let(::textOf), end = End.ARROW, isMarked = i == editor.selected, buttons = listOf(moving(editor, i, -1), moving(editor, i, 1))).onTap {
                editor.select(i)
                show(Kind.BLOCK)
            }
        } + listOfNotNull(
            editor.limit?.let { Row("full", textOf(it), isNote = true, isPassing = true) } ?: Row("add", text(R.string.add_block), icon = R.drawable.ic_add, end = End.ARROW).onTap { editor.select(null); show(Kind.ADD) },
            if (missing.isEmpty()) null else Row("missing", context.getString(R.string.macro_missing, missing.joinToString(transform = ::nameOf)), isNote = true, isPassing = true),
        )
    }

    /** It stays selected, so that the timeline shows where it went. */
    private fun moving(editor: MacroEditor, at: Int, by: Int) = tool(if (by < 0) R.string.move_up else R.string.move_down, if (by < 0) R.drawable.ic_up else R.drawable.ic_down, isDim = at + by !in editor.macro.blocks.indices) {
        use { it.select(at); it.move(by) }
        page.follow(by)
    }

    private fun textOf(limit: MacroEditor.Limit) = when (limit) {
        MacroEditor.Limit.BLOCKS -> context.getString(R.string.blocks_full, Macro.MOST_BLOCKS)
        MacroEditor.Limit.TIME -> context.getString(R.string.time_full, Macro.LONGEST_MS / 1000)
    }

    private fun textOf(problem: MacroEditor.Problem) = text(
        when (problem) {
            MacroEditor.Problem.NEVER_RELEASED -> R.string.never_released
            MacroEditor.Problem.NEVER_PRESSED -> R.string.never_pressed
            MacroEditor.Problem.NO_TIME -> R.string.no_time
        },
    )

    private fun one(editor: MacroEditor, block: Block): List<Row> {
        val control = (block as? Block.Controlling)?.control
        return listOfNotNull(
            control?.let { Row("button", text(R.string.block_button), nameOf(it), R.drawable.ic_buttons, end = End.ARROW).onTap { show(Kind.BUTTON) } },
            if (block is Block.Pressing && (control is Action.Stick || control is Action.Trigger)) Row("movement", text(R.string.movement), text(if (control is Action.Stick) R.string.movement_stick else R.string.movement_trigger), R.drawable.ic_joystick, end = End.ARROW).onTap {
                editor.pointAt = 0
                show(Kind.MOVEMENT)
            } else null,
            Row("after", text(R.string.add_after), editor.limit?.let(::textOf) ?: text(R.string.add_after_detail), R.drawable.ic_add, isDim = editor.limit != null, end = End.ARROW).onTap { if (editor.limit == null) show(Kind.ADD) },
            Row("copy", text(R.string.duplicate), if (editor.limit == null && !editor.canDuplicate) context.getString(R.string.duplicate_long, Macro.LONGEST_MS / 1000) else null, R.drawable.ic_copy, isDim = !editor.canDuplicate).onTap { use { it.duplicate() } },
            if (control is Action.Extra) Row("extras", text(R.string.macro_extras), isNote = true) else null,
            editor.problem?.let { Row("problem", textOf(it), isNote = true, isPassing = true) },
        )
    }

    /** What can come after the selected block, or at the end. */
    private fun addable(editor: MacroEditor): List<Row> {
        fun kind(name: Int, detail: Int, icon: Int, block: (Action) -> Block) = Row(name, text(name), text(detail), icon, end = End.ARROW).onTap {
            making = block
            show(Kind.NEW_BUTTON)
        }
        return listOf(
            kind(R.string.add_hold, R.string.add_hold_detail, R.drawable.ic_hold, MacroEditor::hold),
            kind(R.string.add_press, R.string.add_press_detail, R.drawable.ic_press, MacroEditor::press),
            editor.heldHere.isNotEmpty().let { can ->
                Row("release", text(R.string.add_release), text(if (can) R.string.add_release_detail else R.string.add_release_none), R.drawable.ic_release, isDim = !can, end = End.ARROW).onTap { if (can) show(Kind.RELEASE) }
            },
            Row("wait", text(R.string.block_wait), text(R.string.add_wait_detail), R.drawable.ic_wait, end = End.ARROW).onTap { use { it.add(MacroEditor.wait()) }; show(Kind.BLOCK) },
            Row("record", text(R.string.record), text(R.string.add_record_detail), R.drawable.ic_record, end = End.ARROW).onTap { startRecording(replaces = false) },
        )
    }

    /** What's still pressed there. */
    private fun releasable(editor: MacroEditor) =
        Macro.CONTROLS.filter { it in editor.heldHere }.map { control -> Row(control, nameOf(control)).onTap { use { it.add(Block.Release(control)) }; show(Kind.BLOCK) } }

    private fun leaving(macro: Macro) = listOfNotNull(
        Row("lost", context.getString(if (saved == null) R.string.leave_new else R.string.leave_changed, macro.name), isNote = true, isText = true),
        if (macro.blocks.isEmpty()) null else Row("save", text(R.string.save_macro), icon = R.drawable.ic_save).onTap(::save),
        Row("leave", text(R.string.leave_sure), icon = R.drawable.ic_delete).onTap {
            macros.drop(macro.id)
            leave()
        },
        Row("stay", text(R.string.leave_not), icon = R.drawable.ic_macro).onTap(::back),
    )

    /** The copy is only added once it's saved too. */
    private fun duplicate(macro: Macro): Row {
        val problem = if (isChanged) text(R.string.save_first) else if (!macros.canAdd) context.getString(R.string.macros_full, Macros.MOST) else null
        return Row("copy", text(R.string.duplicate_macro), problem, R.drawable.ic_copy, isDim = problem != null).onTap {
            if (problem != null) return@onTap
            val copy = macros.new(macro.name, macro.blocks) ?: return@onTap
            macros.keep(copy)
            open(copy.id)
        }
    }

    private fun options(macro: Macro) = listOfNotNull(
        Row("name", text(R.string.macro_name), macro.name, R.drawable.ic_rename, end = End.ARROW).onTap(::askName),
        Row("record", text(R.string.record_again), text(R.string.record_again_detail), R.drawable.ic_record, end = End.ARROW).onTap { startRecording(replaces = true) },
        duplicate(macro),
        if (saved == null) null else Row("delete", text(R.string.delete_macro), icon = R.drawable.ic_delete, end = End.ARROW).onTap { show(Kind.DELETE) },
        Row("start", text(R.string.macros_about), isNote = true),
    )

    private fun delete(macro: Macro) = listOf(
        Row("sure", context.getString(R.string.delete_macro_sure, macro.name), isNote = true, isText = true),
        Row("delete", text(R.string.delete_macro), icon = R.drawable.ic_delete).onTap {
            macros.delete(macro.id)
            screen.changed()
            leave()
        },
        Row("keep", text(R.string.delete_group_not), icon = R.drawable.ic_macro).onTap(::back),
    )

    private fun controls(now: Action?, choose: (Action) -> Unit) =
        Macro.CONTROLS.map { control -> Row(control, nameOf(control), end = if (now == null) End.NONE else if (now == control) End.CHOSEN else End.NOT_CHOSEN).onTap { choose(control) } }

    /** Where the stick or trigger of the selected block is. Null if it has neither. */
    private fun movement(editor: MacroEditor, undo: Row): Side? {
        val point = editor.point ?: return null
        val isTrigger = (editor.block as? Block.Pressing)?.control is Action.Trigger
        val at = editor.pointAt
        which.show(at + 1f)
        after.show(point.atMs / 1000f)
        across.show(point.x)
        along.show(-point.y)
        pulled.show(point.x)
        which.visibility = if (editor.points.size > 1) VISIBLE else GONE
        after.visibility = if (at > 0) VISIBLE else GONE
        for (view in listOf(across, along)) view.visibility = if (isTrigger) GONE else VISIBLE
        pulled.visibility = if (isTrigger) VISIBLE else GONE
        drag.show(editor.points, at, isTrigger)
        val rows = listOfNotNull(
            if (at > 0) Row("glide", text(R.string.glide), text(R.string.glide_detail), end = if (point.glides) End.ON else End.OFF).onTap { use { it.point(point.copy(glides = !point.glides)) } } else null,
            Row("about", text(if (editor.canAddPoint) R.string.movement_about else R.string.movement_short), isNote = true),
        )
        val actions = listOf(undo, tool(R.string.add_position, R.drawable.ic_add, isDim = !editor.canAddPoint) { use { it.addPoint() } }, tool(R.string.delete_position, R.drawable.ic_delete, isDim = at == 0) { use { it.removePoint() } })
        return Side(text(R.string.movement), rows, screen.profile, places, actions, Shown.NOT, isTrial = false, below = drag, hasPreview = false)
    }

    private fun askName() = ask(Kind.NAME, ::rename) {
        setText(macro?.name)
        selectAll()
    }

    /** With the keyboard open, as that's all there is to do. */
    private fun ask(kind: Kind, onDone: () -> Unit, start: EditText.() -> Unit) {
        val field = nameField(context, R.string.macro_name, {}, onDone).apply(start)
        show(kind)
        name = field
        update()
        field.post {
            field.requestFocus()
            showKeyboard(field)
        }
    }

    private fun rename() {
        val editor = editor ?: return
        editor.rename(name?.text?.toString().orEmpty())
        macros.keep(editor.macro)
        show(Kind.OPTIONS)
    }

    private fun hideKeyboard() {
        findFocus()?.takeIf { it is EditText }?.let {
            hideKeyboard(it)
            it.clearFocus()
        }
        name = null
    }

    private fun number(name: Int, detail: Int?, by: Float, decimals: Int, change: (Float, MacroEditor) -> Unit) =
        NumberView(context, text(name), detail?.let(::text), by, decimals) { value -> use { change(value, it) } }

    private fun Float.toMs() = (this * 1000).coerceIn(0f, Macro.LONGEST_MS.toFloat()).roundToInt()

    private fun tool(name: Int, icon: Int, isDim: Boolean = false, what: () -> Unit) = Row(name, text(name), icon = icon, isDim = isDim).onTap(what)

    private fun nameOf(control: Action) = context.nameOf(control)

    private fun text(id: Int) = context.getString(id)

    private companion object {
        /** With more buttons than this, the timeline gets more room than the preview. */
        const val FEW = 4
    }
}

/** Everything that a layout's buttons can press. */
fun reachable(profile: Profile): Set<Action> = profile.items.flatMap { if (it.action == Action.DirectionPad) Action.ARROWS else listOf(it.action) }.toSet()
