package com.padoru.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Changes a profile by touch: a tap selects, a drag moves, a pull resizes. Everything is in pixels from the corner of [area].
 * Each of these goes on until [release] and is then one step for [undo].
 *
 * @param sizeOf What the lights take up in each style.
 * @param smallest The smallest half of a control that a finger still hits.
 */
class Editor(start: Profile, private val area: Area, private val sizeOf: (LightsStyle) -> LightsSize, private val smallest: Float) {
    constructor(start: Profile, area: Area, size: LightsSize, smallest: Float) : this(start, area, { size }, smallest)

    var profile = start
        private set

    /** Which of [controls]. */
    var selected: Set<Int> = emptySet()
        private set

    /** Whether taps put a group together, until [finishGroup]. */
    var isGrouping = false
        private set

    /** The group that's being changed meanwhile. Null if it's a new one. */
    private var changing: Int? = null

    /** They can be moved, but not removed or resized. */
    var areLightsSelected = false
        private set

    /** Where a line shows what it snapped to. */
    var guideX: Float? = null
        private set
    var guideY: Float? = null
        private set

    /** What it was before a slider is moved. */
    private var sliding: Profile? = null

    /** What it was before one of its sides is moved. */
    private var stretching: Control? = null

    private val undos = ArrayDeque<Profile>()
    private val redos = ArrayDeque<Profile>()
    val canUndo get() = undos.isNotEmpty()
    val canRedo get() = redos.isNotEmpty()

    /** In the order of [Profile.items]. */
    val controls: List<Control> get() = profile.layout(0f, 0f, area.width, area.height, area.before, area.after).controls
    val lights: Control get() = profile.lights(area, sizeOf(profile.lightsStyle))

    /** How many more there can be. */
    val room get() = MOST - profile.items.size
    val canAdd get() = room > 0
    val isAllSelected get() = selected.isNotEmpty() && selected.size == profile.items.size

    /** Where words of this size are on nothing else at the lower edge, as close to the middle as possible. The middle if there's no room. */
    fun roomBelow(halfWidth: Float, height: Float): Float {
        val middle = area.width / 2
        val low = (controls + lights).filter { it.cy + it.halfHeight > area.height - height }
        return generateSequence(0f) { it + halfWidth / 4 }.takeWhile { it + halfWidth <= middle }.flatMap { sequenceOf(middle + it, middle - it) }
            .find { x -> low.none { abs(it.cx - x) < it.halfWidth + halfWidth } } ?: middle
    }

    /**
     * What's selected on its own, in the middle of the screen and [ZOOM] times as large if there's room. Everything as it is if
     * that's nothing or all.
     */
    val preview: Profile get() {
        return if (selected.isEmpty() || isAllSelected) profile else enlarged(profile, selected.sorted())
    }

    /** How these would look if they were added, in the same way. */
    fun previewOf(actions: List<Action>): Profile = usual(actions).let { enlarged(profile.copy(items = it), it.indices.toList()) }

    private fun enlarged(profile: Profile, which: List<Int>): Profile {
        val all = profile.layout(0f, 0f, area.width, area.height, area.before, area.after).controls
        val shown = Hold(profile, which, which.map { all[it] }, isFree = true)
        val scale = min(ZOOM, FILLED * min(area.width / (shown.right - shown.left), area.height / (shown.bottom - shown.top)))
        val places = placesOf(shown.boxes.map { moved(it, shown, At(area.width / 2, area.height / 2, scale)) }, Anchor.CENTER)
        return profile.copy(items = which.zip(places) { i, place -> profile.items[i].copy(place = place) })
    }

    /** What's being moved or resized, as it was before. */
    private class Hold(val start: Profile, val which: List<Int>, val boxes: List<Control>, val isFree: Boolean) {
        val left = boxes.minOf { it.cx - it.halfWidth }
        val right = boxes.maxOf { it.cx + it.halfWidth }
        val top = boxes.minOf { it.cy - it.halfHeight }
        val bottom = boxes.maxOf { it.cy + it.halfHeight }
        val x = (left + right) / 2
        val y = (top + bottom) / 2
        var dx = 0f
        var dy = 0f
        var scale = 1f

        /** The last one that was allowed. */
        var good = At(x, y, 1f)
    }

    /** Where the middle of it goes, and how large it gets. */
    private data class At(val x: Float, val y: Float, val scale: Float)

    private var hold: Hold? = null
    private val unit = Profile.unit(area.width, area.height)

    fun tap(x: Float, y: Float) {
        release()
        if (isGrouping) return toggle(x, y)
        val hit = at(x, y)
        areLightsSelected = hit == null && isOnLights(x, y)
        if (hit == null) {
            selected = emptySet()
            return
        }
        // The first tap means the largest group, and each one after that goes further in.
        val levels = groupsOf(hit)
        selected = levels.firstOrNull { selected.isEmpty() || !it.containsAll(selected) } ?: levels.last()
    }

    /** Selects more, or one less. A group comes as a whole, unless a part of it is selected already. */
    private fun toggle(x: Float, y: Float) {
        areLightsSelected = false
        val hit = at(x, y) ?: return
        val group = groupsOf(hit).first()
        selected = if (hit in selected) selected - hit else if (group.any { it in selected }) selected + hit else selected + group
    }

    /** Everything whose middle is in a frame between these two corners, and [also]. */
    fun selectIn(x1: Float, y1: Float, x2: Float, y2: Float, also: Set<Int> = emptySet()) {
        release()
        areLightsSelected = false
        selected = also + controls.withIndex().filter { (_, it) -> it.cx in min(x1, x2)..max(x1, x2) && it.cy in min(y1, y2)..max(y1, y2) }.map { it.index }
    }

    /** Exactly these, whatever groups they're in. */
    fun select(which: Set<Int>) {
        release()
        areLightsSelected = false
        selected = which.filter { it in profile.items.indices }.toSet()
    }

    fun selectAll() {
        release()
        areLightsSelected = false
        selected = profile.items.indices.toSet()
    }

    /** Whether a drag from there moves what's selected. */
    fun holds(x: Float, y: Float): Boolean {
        if (areLightsSelected) return isOnLights(x, y)
        val hit = at(x, y)
        if (hit != null) return hit in selected
        val boxes = controls.let { all -> selected.map { all[it] } }
        return boxes.isNotEmpty() && !isOnLights(x, y) && x in boxes.minOf { it.cx - it.halfWidth }..boxes.maxOf { it.cx + it.halfWidth } &&
            y in boxes.minOf { it.cy - it.halfHeight }..boxes.maxOf { it.cy + it.halfHeight }
    }

    /** A drag starts there, so this selects what's there if it isn't yet. Returns false if there's nothing to move. */
    fun grab(x: Float, y: Float): Boolean {
        if (!holds(x, y)) {
            if (at(x, y) == null && !isOnLights(x, y)) return false
            tap(x, y)
        }
        return true
    }

    private fun at(x: Float, y: Float): Int? {
        val all = controls
        val hit = PadLayout(all).hit(x, y) ?: return null
        return if (isOnLights(x, y) && hit.distance(x, y) > 1) null else all.indexOfFirst { it === hit }
    }

    private fun isOnLights(x: Float, y: Float) = lights.distance(x, y) <= 1

    /** Everything that's moved with it, from the largest group to only itself. */
    private fun groupsOf(index: Int): List<Set<Int>> = profile.items[index].groups.reversed().map(::membersOf) + listOf(setOf(index))

    private fun membersOf(group: Int, items: List<Item> = profile.items) = items.indices.filter { group in items[it].groups }.toSet()

    fun drag(dx: Float, dy: Float) = change { it.dx += dx; it.dy += dy }

    /** @param factor Compared to how large it is now. Always both ways, so that nothing loses its proportions. */
    fun resize(factor: Float) {
        if (!areLightsSelected) change { it.scale = (it.scale * factor).coerceIn(limits(it)) }
    }

    /** Whether the sides of what's selected can be moved. Only for one button, as a group would lose its proportions. */
    val canStretch get() = !isGrouping && !areLightsSelected && selected.size == 1 && shapes.isNotEmpty()

    /** Moves one side, while the other one stays. @param by How far outwards since the finger came down. */
    fun stretch(side: Edge, by: Float) {
        if (!canStretch) return
        val i = selected.single()
        if (stretching == null) {
            release()
            sliding = profile
            stretching = controls[i]
        }
        val from = stretching ?: return
        val half = if (side.isVertical) from.halfHeight else from.halfWidth
        val room = when (side) {
            Edge.TOP -> from.cy + half
            Edge.BOTTOM -> area.height - from.cy + half
            Edge.LEFT -> from.cx + half + area.before
            Edge.RIGHT -> area.width + area.after - from.cx + half
        } / 2
        val new = (half + by / 2).coerceIn(min(smallest, half), max(half, min(LARGEST * unit, room)))
        val moved = (new - half) * if (side == Edge.TOP || side == Edge.LEFT) -1 else 1
        val box = if (side.isVertical) from.copy(cy = from.cy + moved, halfHeight = new) else from.copy(cx = from.cx + moved, halfWidth = new)
        if (isBlocked(box) && !isBlocked(from)) return
        profile = profile.copy(items = profile.items.mapIndexed { at, item -> if (at == i) item.copy(place = placesOf(listOf(box), item.place.anchor).single()) else item })
    }

    /** Whether the player number is next to them. */
    fun showPlayer(isShown: Boolean) = change(profile.copy(showsPlayer = isShown))

    /** They get out of the way if they're larger now. */
    fun lightsStyle(style: LightsStyle) {
        release()
        val new = profile.copy(lightsStyle = style)
        val box = new.lights(area, sizeOf(style))
        if (!areLightsSelected || !isBlocked(box)) return step(new)
        val hold = Hold(new, emptyList(), listOf(box), isFree = false)
        step(free(hold, At(hold.x, hold.y, 1f), box.halfWidth, box.halfHeight)?.let { placed(hold, it) } ?: new)
    }

    /** The finger is gone. */
    fun release() {
        (hold?.start ?: sliding)?.let { if (it != profile) remember(it) }
        hold = null
        sliding = null
        stretching = null
        guideX = null
        guideY = null
    }

    /** Puts new ones where there's room. Several become a group, placed as in the standard layout. */
    fun add(actions: List<Action>) {
        if (actions.isEmpty() || actions.size > room) return
        insert(profile.copy(items = usual(actions)))
    }

    /** A new one as it usually is, or like the one that's there already. */
    fun usual(action: Action): Item = usual(listOf(action)).single()

    /** An editor for only [item], to set it up before it's added. */
    fun trying(item: Item) = Editor(profile.copy(items = listOf(item)), area, sizeOf, smallest).apply { selectAll() }

    fun previewOf(item: Item): Profile = enlarged(profile.copy(items = listOf(item)), listOf(0))

    fun add(item: Item) {
        if (canAdd) insert(profile.copy(items = listOf(item)))
    }

    /** What's selected, to be added to any layout. Null if it isn't a group. */
    val part: Profile? get() {
        val own = ownGroup ?: return null
        val which = selected.sorted()
        // All from the same edge, so that they stay together on every screen.
        val places = placesOf(controls.let { all -> which.map { all[it] } }, Anchor.CENTER)
        val items = which.zip(places) { i, place -> profile.items[i].let { it.copy(place = place, groups = it.groups.take(it.groups.indexOf(own) + 1)) } }
        return Profile("group", profile.groupNames.getValue(own), Preset.EMPTY, items, groupNames = profile.groupNames, extras = profile.extras, starts = profile.starts.filter { !it.isCombination }).withGroupNames().withExtras()
    }

    /** Puts a [part] of any layout where there's room. */
    fun add(part: Profile) {
        if (part.items.isEmpty() || part.items.size > room) return
        val first = newGroup()
        val groups = part.groupNames.keys.sorted()
        fun new(group: Int) = first + groups.indexOf(group)
        // An extra key that's in this layout already stays as it is here.
        insert(part.copy(items = part.items.map { it.copy(groups = it.groups.map(::new)) }, groupNames = part.groupNames.mapKeys { new(it.key) }))
    }

    /** As it would look in this layout. */
    fun previewOf(part: Profile): Profile = enlarged(part.copy(look = profile.look), part.items.indices.toList())

    private fun usual(actions: List<Action>): List<Item> {
        val group = if (actions.size == 1) emptyList() else listOf(newGroup())
        return actions.map { action ->
            val own = profile.items.find { it.action == action }.takeIf { actions.size == 1 } ?: Presets.usual(action)
            own.copy(steering = null, groups = group, full = null, turbo = action.usualTurbo, press = null, end = null, alwaysTurbo = true, look = Look())
        }
    }

    /** The same ones again, beside the first. */
    fun duplicate() {
        if (selected.isEmpty() || selected.size > room) return
        val items = selected.sorted().map { profile.items[it] }
        val first = newGroup()
        val inside = items.flatMap { it.groups }.distinct().filter { selected.containsAll(membersOf(it)) }
        insert(profile.copy(items = items.map { item -> item.copy(groups = item.groups.filter { it in inside }.map { first + inside.indexOf(it) }) }))
    }

    /** Adds everything in [new], as large as it is there. */
    private fun insert(new: Profile) {
        release()
        stopGroup()
        val boxes = new.layout(0f, 0f, area.width, area.height, area.before, area.after).controls
        val hold = Hold(profile, emptyList(), boxes, isFree = true)
        val (x, y) = roomFor((hold.right - hold.left) / 2, (hold.bottom - hold.top) / 2)
        val places = placesOf(boxes.map { moved(it, hold, At(x, y, 1f)) })
        val before = profile.items
        step(profile.copy(
            items = before + new.items.zip(places) { item, place -> item.copy(place = place) },
            groupNames = new.groupNames + profile.groupNames,
            extras = new.extras + profile.extras,
            starts = profile.starts + new.starts.filter { it !in profile.starts && it.by.none { key -> key is Action.Extra && key.number in profile.extras } },
        ))
        areLightsSelected = false
        selected = (before.size until profile.items.size).toSet()
    }

    /** The middle of where something this large covers as little as possible, and never the lights. What's selected counts far more than the rest. Close to the middle of the screen. */
    fun roomFor(halfWidth: Float, halfHeight: Float): Pair<Float, Float> {
        fun steps(size: Float, half: Float): List<Float> = if (2 * half >= size) listOf(size / 2) else generateSequence(half) { it + STEP * unit }.takeWhile { it <= size - half }.toList() + (size - half)
        fun shared(a: Control, x: Float, y: Float) =
            max(0f, a.halfWidth + halfWidth - abs(a.cx - x)).coerceAtMost(2 * min(a.halfWidth, halfWidth)) * max(0f, a.halfHeight + halfHeight - abs(a.cy - y)).coerceAtMost(2 * min(a.halfHeight, halfHeight))
        val all = controls
        val lights = lights
        val places = steps(area.width, halfWidth).flatMap { x -> steps(area.height, halfHeight).map { y -> x to y } }
        return places.filter { (x, y) -> shared(lights, x, y) <= 0 }.ifEmpty { places }
            .minWith(compareBy({ (x, y) -> all.withIndex().sumOf { (i, it) -> shared(it, x, y).toDouble() * if (i in selected && !isAllSelected) 100 else 1 } }, { (x, y) -> hypot(x - area.width / 2, y - area.height / 2) }))
    }

    fun remove() {
        if (selected.isEmpty()) return
        release()
        stopGroup()
        step(profile.copy(items = profile.items.filterIndexed { i, _ -> i !in selected }))
        selected = emptySet()
    }

    /** The group that's exactly what's selected. */
    val isOneGroup get() = ownGroup != null
    private val ownGroup get() = selected.takeIf { it.size > 1 }?.let { all -> profile.items[all.first()].groups.find { membersOf(it) == all } }
    val canGroup get() = selected.size > 1 && ownGroup == null

    /** What the selected group is called. Null if that's not what's selected. */
    val groupName get() = ownGroup?.let { profile.groupNames[it] }

    /** From now on, taps add to what's selected, or take out of it. Adding to a group makes a new one around it. */
    fun startGroup() {
        release()
        areLightsSelected = false
        changing = ownGroup
        if (changing == null && isAllSelected) selected = emptySet() // As in a new layout, where that's only for fitting the screen.
        isGrouping = true
    }

    /** What's selected is the group. */
    fun finishGroup() {
        val group = changing
        stopGroup()
        if (group == null) return group()
        val before = membersOf(group)
        val isOutermost = profile.items[before.first()].groups.last() == group
        if (isOutermost && selected.containsAll(before)) group() else regroup(group, before)
    }

    /** Leaves all groups as they were. */
    fun stopGroup() {
        isGrouping = false
        changing = null
    }

    /** From now on, a tap on one of them selects all of them. Groups in it stay, and so do those around it. */
    fun group() {
        if (!canGroup) return
        release()
        val new = newGroup()
        val items = profile.items.mapIndexed { i, item ->
            val members = item.groups.associateWith(::membersOf)
            if (i !in selected) item
            else item.copy(groups = item.groups.filter { selected.containsAll(members.getValue(it)) } + new + item.groups.filter { members.getValue(it).containsAll(selected) })
        }
        step(profile.copy(items = items, groupNames = profile.groupNames + (new to profile.nextGroupName())))
    }

    /** Makes [group] what's selected. It stays in the groups around it, and those that leave it do too. */
    private fun regroup(group: Int, before: Set<Int>) {
        if (selected == before) return
        release()
        val around = profile.items[before.first()].groups.let { it.drop(it.indexOf(group) + 1) }
        val inside = { item: Item -> item.groups.filter { it != group && it !in around && (before + selected).containsAll(membersOf(it)) } }
        step(profile.copy(items = profile.items.mapIndexed { i, item ->
            when (i) {
                in selected -> item.copy(groups = inside(item) + group + around)
                in before -> item.copy(groups = around)
                else -> item
            }
        }, groupNames = if (isUsualName(group, before)) profile.groupNames + (group to profile.nextGroupName()) else profile.groupNames))
    }

    /** Whether the template named it for what was in it, so that it's wrong for anything else. */
    private fun isUsualName(group: Int, members: Set<Int>): Boolean {
        val usual = Presets.nameOf(members.map { profile.items[it].action }) ?: return false
        return profile.groupNames.getValue(group).startsWith(usual)
    }

    /** Dissolves the group, but not those in it. */
    fun ungroup() {
        val own = ownGroup ?: return
        set { it.copy(groups = it.groups - own) }
    }

    fun renameGroup(name: String) {
        val own = ownGroup ?: return
        release()
        step(profile.copy(groupNames = profile.groupNames + (own to cleanName(name, profile.groupNames.getValue(own)))))
    }

    /** The layout itself. */
    fun rename(name: String) {
        release()
        step(profile.copy(name = cleanName(name, profile.name)))
    }

    private fun newGroup() = (profile.items.flatMap { it.groups }.maxOrNull() ?: 0) + 1

    /** How the selected stick or D-pad is used. Null for everything else. */
    val steering: Steering? get() = selected.singleOrNull()?.let { controls[it].usedAs }

    fun steer(to: Steering) {
        if (steering != null) set { it.copy(steering = to.takeIf { _ -> to != it.action.ownSteering }) }
    }

    val isTrigger get() = selected.singleOrNull()?.let { controls[it].action } is Action.Trigger

    /** Where the selected trigger is 1. Null if it's tactile. */
    val full: Edge? get() = selected.singleOrNull()?.let { controls[it].full }

    /** Makes it linear, or tactile if [full] is null. */
    fun pull(full: Edge?) {
        if (isTrigger) set { it.copy(full = full) }
    }

    private val fast get() = selected.filter { profile.items[it].action.canRepeat }

    /** Whether anything that's selected can have turbo. */
    val hasTurbo get() = fast.isNotEmpty()

    /** See [Item.turbo]. More than one if they differ. */
    val turbo: Set<Int?> get() = fast.map { profile.items[it].turbo }.toSet()

    fun turbo(rate: Int?) = set { if (it.action.canRepeat) it.copy(turbo = rate) else it }

    /** How fast they are right now, whether by the layout or on their own, and who is: the fastest first, and null for those without turbo. */
    val turboNow: Map<Int?, List<Member>> get() = whoHas(fast) { profile.turboOf(it) }.toSortedMap(compareByDescending { it ?: Turbo.OFF })

    private fun <T> whoHas(items: List<Int>, what: (Item) -> T): Map<T, List<Member>> {
        val numbers = selected.sorted().zip(numbers).toMap()
        return items.sortedWith(fromLeft).groupBy({ what(profile.items[it]) }) { Member(profile.items[it].action, numbers[it]) }
    }

    private val fromLeft get() = controls.let { all -> compareBy<Int>({ all[it].cx }, { all[it].cy }) }

    /** For each item of the [preview], which one it is of those that are selected and do the same, from the left. Null if it's the only one. */
    val numbers: List<Int?> get() = controls.let { all ->
        selected.sorted().map { one ->
            val same = selected.filter { all[it].action == all[one].action }.sortedWith(fromLeft)
            if (same.size > 1) same.indexOf(one) + 1 else null
        }
    }

    /** Whether the user left turbo on for any of them. At the default, that's so even while the layout has none. */
    val isTurboOn get() = if (turbo.size == 1) Turbo.OFF !in turbo else turboNow.keys.any { it != null }

    /** Of those with their own speed, who has it without the turbo button too. */
    val alwaysTurboNow: Map<Boolean, List<Member>> get() = whoHas(fast.filter { i -> profile.items[i].turbo.let { it != null && it != Turbo.OFF } }) { it.alwaysTurbo }.toSortedMap(reverseOrder())

    fun alwaysTurbo(isOn: Boolean) = set { if (it.action.canRepeat) it.copy(alwaysTurbo = isOn) else it }

    fun switchTurbo(isOn: Boolean) = profile.let { before -> set { if (!it.action.canRepeat) it else it.copy(turbo = if (isOn) before.turnedOn(it) else Turbo.OFF) } }

    /** For every button without its own. */
    fun layoutTurbo(rate: Int) = change(profile.copy(turbo = rate))

    private val ownExtra get() = (selected.singleOrNull()?.let { profile.items[it].action } as? Action.Extra)?.number

    /** The selected extra key. Null for everything else. */
    val extra: ExtraKey? get() = ownExtra?.let(profile::extra)

    /** What starts its macro. */
    val extraStart: Set<Action>? get() = ownExtra?.let { setOf(Action.Extra(it)) }

    /** @param before The combination that this one was until now. */
    fun start(start: Start, before: Set<Action> = start.by) {
        val all = profile.starts.filter { it.by != start.by || it.by == before }
        change(profile.copy(starts = if (all.any { it.by == before }) all.map { if (it.by == before) start else it } else all + start))
    }

    fun startNot(by: Set<Action>) = change(profile.copy(starts = profile.starts.filter { it.by != by }))

    fun renameExtra(name: String) {
        val own = ownExtra ?: return
        val key = profile.extra(own)
        change(profile.copy(extras = profile.extras + (own to ExtraKey(cleanName(name, key.name, ExtraKey.LONGEST)))))
    }

    private val pressed get() = controls.let { all -> selected.filter { i -> all[i].usedAs != Steering.STICK || all[i].action == Action.DirectionPad } }

    /** Linear triggers, unless anything else is selected too. */
    private val pulled get() = selected.filter { profile.items[it].full != null }.takeIf { it.size == selected.size }.orEmpty()

    /** Whether anything that's selected can be pressed. A joystick is only pushed. */
    val hasPress get() = pressed.isNotEmpty()

    /** Whether the end of a linear trigger can be set on its own. Together with other buttons, it's like [press]. */
    val hasEnd get() = pulled.isNotEmpty()

    /** See [Item.press]. More than one if they differ. */
    val press: Set<Strength?> get() = pressed.map { profile.items[it].press }.toSet()
    val end: Set<Strength?> get() = pulled.map { profile.items[it].end }.toSet()

    /** The same for how strong they feel, the strongest first. */
    val pressNow: Map<Strength, List<Member>> get() = whoHas(pressed) { it.press ?: profile.press }.toSortedMap(reverseOrder())
    val endNow: Map<Strength, List<Member>> get() = whoHas(pulled) { it.end ?: profile.press }.toSortedMap(reverseOrder())

    /** Who vibrates with each press of their turbo, and who doesn't. */
    val feelsTurboNow: Map<Boolean, List<Member>> get() = whoHas(fast) { it.feelsTurbo }.toSortedMap(reverseOrder())

    /** As with [isTurboOn]. */
    val isPressOn get() = isOn(press, pressNow)
    val isEndOn get() = isOn(end, endNow)

    private fun isOn(own: Set<Strength?>, now: Map<Strength, List<Member>>) = if (own.size == 1) Strength.OFF !in own else now.keys.any { it != Strength.OFF }

    fun switchPress(isOn: Boolean) = profile.let { before -> setPress { if (isOn) before.turnedOn(it) else Strength.OFF } }

    fun switchEnd(isOn: Boolean) = profile.let { before -> set { it.copy(end = if (isOn) before.turnedOn(it.end) else Strength.OFF) } }

    /** Whether all of the selected buttons that can have turbo vibrate each time. Null if none can. */
    val feelsTurbo: Boolean? get() = fast.ifEmpty { null }?.all { profile.items[it].feelsTurbo }

    fun feelTurbo(each: Boolean) = set { if (it.action.canRepeat) it.copy(feelsTurbo = each) else it }

    fun feelPress(strength: Strength?) = setPress { strength }

    private fun setPress(what: (Strength?) -> Strength?) {
        val withEnd = !hasEnd
        set { it.copy(press = what(it.press), end = if (withEnd && it.full != null) what(it.end) else it.end) }
    }

    fun feelEnd(strength: Strength?) = set { it.copy(end = strength) }

    /** For every button without its own. */
    fun layoutPress(strength: Strength) = change(profile.copy(press = strength))

    /** Whether what's moved lines up with the rest. Only while changing this layout. */
    fun snap(isOn: Boolean) = change(profile.copy(snaps = isOn))

    /** See [Profile.blinks]. */
    fun blink(isOn: Boolean) = change(profile.copy(blinks = isOn))

    /** The shapes that everything that's selected can have. */
    val shapes: List<Shape> get() = selected.map { Shape.all(profile.items[it].action) }.reduceOrNull { all, those -> all.filter { it in those } }.orEmpty()

    /** Where they are and what shape they have. */
    val places: List<Place> get() = selected.map { profile.items[it].place }

    /** More than one if they differ. */
    val shape: Set<Shape> get() = places.map { it.shape }.toSet()

    /** Each stays where it is, but on the screen and beside the lights. */
    fun shape(shape: Shape) {
        release()
        val changed = profile.copy(items = profile.items.mapIndexed { i, item -> if (i in selected) item.copy(place = shape.of(item.place)) else item })
        val boxes = changed.layout(0f, 0f, area.width, area.height, area.before, area.after).controls
        step(changed.copy(items = changed.items.mapIndexed { i, item ->
            if (item == profile.items[i]) return@mapIndexed item
            val hold = Hold(changed, listOf(i), listOf(boxes[i]), isFree = false)
            val at = At(hold.x, hold.y, 1f)
            item.copy(place = placesOf(listOf(moved(boxes[i], hold, free(hold, at, boxes[i].halfWidth, boxes[i].halfHeight) ?: at)), item.place.anchor).single())
        }))
    }

    /** What's selected, or the layout, gets a ready-made look. Null is for the layout's. */
    fun style(style: Style?) = change(
        if (selected.isEmpty()) profile.copy(look = (style?.look ?: Look.USUAL).keeping(profile.look))
        else profile.copy(items = profile.items.mapIndexed { i, item -> if (i in selected) item.copy(look = (style?.look ?: Look()).keeping(item.look)) else item }),
    )

    /** What a part of the look is about. Letters are only for what has some. */
    private fun drawn(part: LookPart<*>) = selected.filter { part.isFor(profile.items[it].action) }

    /** Whether the look of letters can be set. */
    val hasLetters get() = selected.isEmpty() || drawn(LookPart.LETTERS).isNotEmpty()

    /** Whether [part] makes sense for anything that's selected, or anywhere in the layout. */
    fun has(part: LookPart<*>) = if (selected.isEmpty()) profile.items.isEmpty() || profile.items.any { part.isFor(it.action) } else drawn(part).isNotEmpty()

    /** Whether nothing but sticks is selected. */
    val isSticks get() = selected.isNotEmpty() && selected.all { profile.items[it].action is Action.Stick }

    /** Whether other controllers have other letters there. */
    val hasSigns get() = selected.isEmpty() || selected.any { Look.hasSigns(profile.items[it].action) }

    /** Whether the user can type what's on it. Extra keys have a name for that. */
    val canWrite get() = selected.size == 1 && hasLetters && extra == null

    /** The same for the colours that only A, B, X and Y have. */
    val hasFace get() = selected.isEmpty() || selected.any { profile.items[it].action in Look.FACE }

    /** What's chosen for what's selected, or for the layout if that's nothing. More than one if they differ. */
    fun <T : Any> own(part: LookPart<T>): Set<T?> = if (selected.isEmpty()) setOf(part.of(profile.look)) else drawn(part).map { part.of(profile.items[it].look) }.toSet()

    /** What that comes to, and who has it. */
    fun <T : Any> now(part: LookPart<T>): Map<T?, List<Member>> = if (selected.isEmpty()) mapOf(part.of(profile.look) to emptyList()) else whoHas(drawn(part)) { part.of(profile.lookOf(it)) }

    fun <T : Any> look(part: LookPart<T>, value: T?) = change(looking(part, value))

    /** The same while a slider is moved. All of it is one step, which ends with [release]. */
    fun <T : Any> slide(part: LookPart<T>, value: T?) {
        if (sliding == null) {
            release()
            sliding = profile
        }
        profile = looking(part, value)
    }

    private fun <T : Any> looking(part: LookPart<T>, value: T?): Profile {
        if (selected.isEmpty()) return profile.copy(look = part.with(profile.look, value).withoutUsual())
        val which = drawn(part)
        return profile.copy(items = profile.items.mapIndexed { i, item -> if (i in which) item.copy(look = part.with(item.look, value)) else item })
    }

    /** Whether any of them has something that isn't the layout's. */
    val hasOwnLook get() = selected.any { profile.items[it].look.current != Look() }

    /** What the layout makes of the game's rumble. */
    fun rumble(new: Rumble) = change(profile.copy(rumble = new))

    private fun change(new: Profile) {
        release()
        step(new)
    }

    fun undo() = go(undos, redos)

    fun redo() = go(redos, undos)

    /** As one step, so that it can be undone. */
    fun replace(with: Profile) {
        release()
        stopGroup()
        step(with)
        keepSelected()
    }

    /** Changes all that are selected, as one step. */
    private fun set(change: (Item) -> Item) {
        release()
        step(profile.copy(items = profile.items.mapIndexed { i, it -> if (i in selected) change(it) else it }))
    }

    private fun step(changed: Profile) {
        val new = tidy(changed)
        if (new == profile) return
        remember(profile)
        profile = new
    }

    /** Without groups of one, and without those that have the same buttons as one around them. */
    private fun tidy(profile: Profile): Profile {
        val members = profile.items.flatMap { it.groups }.distinct().associateWith { membersOf(it, profile.items) }
        return profile.copy(items = profile.items.map { item ->
            item.copy(groups = item.groups.filterIndexed { i, group -> members.getValue(group).let { all -> all.size > 1 && item.groups.drop(i + 1).none { members[it] == all } } })
        }).withGroupNames().withExtras()
    }

    private fun remember(before: Profile) {
        undos.addLast(before)
        if (undos.size > UNDOS) undos.removeFirst()
        redos.clear()
    }

    private fun go(from: ArrayDeque<Profile>, to: ArrayDeque<Profile>) {
        release()
        stopGroup()
        val next = from.removeLastOrNull() ?: return
        to.addLast(profile)
        val isSame = next.items.size == profile.items.size
        profile = next
        if (!isSame) selected = emptySet() // They have other numbers now.
    }

    private fun keepSelected() {
        selected = selected.filter { it < profile.items.size }.toSet()
    }

    private fun change(how: (Hold) -> Unit) {
        val which = selected.sorted()
        val boxes = if (areLightsSelected) listOf(lights) else controls.let { all -> which.map { all[it] } }
        if (boxes.isEmpty()) return
        // One that's on the lights already, as on another screen, has to get away from there.
        val now = hold ?: Hold(profile, which, boxes, isFree = boxes.any(::isBlocked)).also { hold = it }
        how(now)
        show(now)
    }

    private fun show(hold: Hold) {
        guideX = null
        guideY = null
        if (hold.dx == 0f && hold.dy == 0f && hold.scale == 1f) {
            hold.good = At(hold.x, hold.y, 1f)
            profile = hold.start
            return
        }
        if (isAllSelected && hold.scale != 1f) return resizeAll(hold)
        val halfWidth = (hold.right - hold.left) / 2 * hold.scale
        val halfHeight = (hold.bottom - hold.top) / 2 * hold.scale
        val others = controls.filterIndexed { i, _ -> areLightsSelected || i !in selected } + listOfNotNull(lights.takeUnless { areLightsSelected })
        // Only the way it's being moved, and not while it's being resized.
        val lineX = if (!profile.snaps || hold.dx == 0f || hold.scale != 1f) null else snap(hold.x + hold.dx, halfWidth, others.map { it.cx to it.halfWidth } + (area.width / 2 to 0f))
        val lineY = if (!profile.snaps || hold.dy == 0f || hold.scale != 1f) null else snap(hold.y + hold.dy, halfHeight, others.map { it.cy to it.halfHeight } + (area.height / 2 to 0f))
        val wanted = At(
            within(lineX?.first ?: (hold.x + hold.dx), halfWidth, -area.before, area.width + area.after),
            within(lineY?.first ?: (hold.y + hold.dy), halfHeight, 0f, area.height),
            hold.scale,
        )
        val now = if (hold.isFree) wanted else free(hold, wanted, halfWidth, halfHeight) ?: hold.good
        hold.good = now
        hold.scale = now.scale
        if (now.x == lineX?.first) guideX = lineX.second
        if (now.y == lineY?.first) guideY = lineY.second
        profile = placed(hold, now)
    }

    /**
     * Everything is as wide as the screen, so as one it couldn't get any larger. The left, the right and the middle each change
     * evenly instead, from where the thumbs are. Once there's no room above, only the groups still grow, each where it is.
     */
    private fun resizeAll(hold: Hold) {
        val items = hold.start.items.toMutableList()
        val parts = together(hold).map { which -> Hold(hold.start, which, which.map { hold.boxes[it] }, isFree = false) }
        for ((side, sides) in parts.groupBy { part -> items[part.which.first()].place.anchor }) {
            val left = sides.minOf { it.left }
            val right = sides.maxOf { it.right }
            val from = when (side) { Anchor.LEFT -> left; Anchor.CENTER -> area.width / 2; Anchor.RIGHT -> right }
            val apart = min(hold.scale, (hold.bottom / (hold.bottom - sides.minOf { it.top })).coerceAtLeast(1f))
            for (part in sides) {
                val halfWidth = (part.right - part.left) / 2 * hold.scale
                val halfHeight = (part.bottom - part.top) / 2 * hold.scale
                val wanted = At(
                    within(from + (part.x - from) * apart, halfWidth, -area.before, area.width + area.after),
                    within(hold.bottom + (part.y - hold.bottom) * apart, halfHeight, 0f, area.height),
                    hold.scale,
                )
                val at = free(part, wanted, halfWidth, halfHeight)
                if (at == null && !hold.isFree) {
                    hold.scale = hold.good.scale
                    return
                }
                for ((i, place) in part.which.zip(placesOf(part.boxes.map { moved(it, part, at ?: wanted) }, side))) items[i] = items[i].copy(place = place)
            }
        }
        hold.good = At(hold.x, hold.y, hold.scale)
        profile = hold.start.copy(items = items)
    }

    /** What's held, by its largest groups. One around everything doesn't count, as its parts belong to different edges. */
    private fun together(hold: Hold): Collection<List<Int>> {
        val items = hold.start.items
        val held = hold.which.toSet()
        val inside = items.flatMap { it.groups }.distinct().filter { group -> membersOf(group, items).let { held.containsAll(it) && it.size < items.size } }.toSet()
        return hold.which.groupBy { i -> items[i].groups.lastOrNull { it in inside } ?: (-i - 1) }.values
    }

    /** [wanted], or the closest place beside what's in the way. Null if there's none. */
    private fun free(hold: Hold, wanted: At, halfWidth: Float, halfHeight: Float): At? {
        fun isFree(at: At) = hold.boxes.none { isBlocked(moved(it, hold, at)) }
        if (isFree(wanted)) return wanted
        val obstacles = if (areLightsSelected) controls else listOf(lights)
        var tries = listOf(wanted)
        // Beside one of them can be on another one.
        repeat(3) {
            tries = tries.flatMap { at ->
                hold.boxes.map { moved(it, hold, at) }.flatMap { box ->
                    obstacles.filter { abs(it.cx - box.cx) < it.halfWidth + box.halfWidth && abs(it.cy - box.cy) < it.halfHeight + box.halfHeight }.flatMap {
                        val x = it.halfWidth + box.halfWidth
                        val y = it.halfHeight + box.halfHeight
                        listOf(
                            at.copy(x = at.x + it.cx - x - box.cx), at.copy(x = at.x + it.cx + x - box.cx),
                            at.copy(y = at.y + it.cy - y - box.cy), at.copy(y = at.y + it.cy + y - box.cy),
                        )
                    }
                }
            }.filter { within(it.x, halfWidth, -area.before, area.width + area.after) == it.x && within(it.y, halfHeight, 0f, area.height) == it.y }
                .distinct().sortedBy { hypot(it.x - wanted.x, it.y - wanted.y) }.take(TRIES)
            tries.firstOrNull(::isFree)?.let { return it }
        }
        return null
    }

    /** The middle and the line for the closest edge or middle of [others], if one is close. */
    private fun snap(middle: Float, half: Float, others: List<Pair<Float, Float>>): Pair<Float, Float>? {
        val lines = others.flatMap { (at, size) ->
            listOf(at to at) + if (size == 0f) emptyList() else listOf(at - size, at + size).flatMap { edge -> listOf(edge + half to edge, edge - half to edge) }
        }
        return lines.minByOrNull { abs(it.first - middle) }?.takeIf { abs(it.first - middle) <= SNAP * unit }
    }

    private fun limits(hold: Hold): ClosedFloatingPointRange<Float> {
        val small = hold.boxes.maxOf { smallest / min(it.halfWidth, it.halfHeight) }.coerceAtMost(1f)
        val parts = if (isAllSelected) together(hold).map { which -> which.map { hold.boxes[it] } } else listOf(hold.boxes)
        val large = min(
            parts.minOf { part ->
                min(
                    (area.before + area.width + area.after) / (part.maxOf { it.cx + it.halfWidth } - part.minOf { it.cx - it.halfWidth }),
                    area.height / (part.maxOf { it.cy + it.halfHeight } - part.minOf { it.cy - it.halfHeight }),
                )
            },
            hold.boxes.minOf { LARGEST * unit / max(it.halfWidth, it.halfHeight) },
        ).coerceAtLeast(1f)
        return small..large
    }

    private fun moved(box: Control, hold: Hold, at: At) = box.copy(
        cx = at.x + (box.cx - hold.x) * at.scale,
        cy = at.y + (box.cy - hold.y) * at.scale,
        halfWidth = box.halfWidth * at.scale,
        halfHeight = box.halfHeight * at.scale,
    )

    private fun placed(hold: Hold, at: At): Profile {
        if (areLightsSelected) return hold.start.copy(lights = placesOf(listOf(moved(hold.boxes.single(), hold, at))).single().let { Spot(it.anchor, it.x, it.y) })
        val items = hold.start.items.toMutableList()
        for (which in together(hold)) {
            val places = placesOf(which.map { moved(hold.boxes[hold.which.indexOf(it)], hold, at) })
            for ((i, place) in which.zip(places)) items[i] = items[i].copy(place = place)
        }
        return hold.start.copy(items = items)
    }

    /** In layout units. All from the same edge, which is the closest one if none is given, or a group would be torn apart on a wider screen. */
    private fun placesOf(boxes: List<Control>, from: Anchor? = null): List<Place> {
        val middle = (boxes.minOf { it.cx - it.halfWidth } + boxes.maxOf { it.cx + it.halfWidth }) / 2
        val anchor = from ?: Anchor.entries.minBy { abs(middle - edge(it)) }
        return boxes.map {
            val x = (it.cx - edge(anchor)) / unit
            Place(anchor, if (anchor == Anchor.RIGHT) -x else x, (it.cy - area.height) / unit + Profile.HEIGHT, it.halfWidth / unit, it.halfHeight / unit, it.round, it.corners)
        }
    }

    private fun edge(anchor: Anchor) = when (anchor) {
        Anchor.LEFT -> 0f
        Anchor.CENTER -> area.width / 2
        Anchor.RIGHT -> area.width
    }

    /** Nothing may be on the lights, as they're also the button for the menu. */
    private fun isBlocked(box: Control) = if (areLightsSelected) controls.any { overlaps(it, box) } else overlaps(box, lights)

    private fun overlaps(control: Control, lights: Control): Boolean {
        val dx = abs(control.cx - lights.cx) - lights.halfWidth
        val dy = abs(control.cy - lights.cy) - lights.halfHeight
        return if (control.round && abs(control.halfWidth - control.halfHeight) < 1) hypot(max(dx, 0f), max(dy, 0f)) < control.halfWidth - TOUCHING else dx < control.halfWidth - TOUCHING && dy < control.halfHeight - TOUCHING
    }

    companion object {
        /** More than anyone needs, and few enough to draw and to search in. */
        const val MOST = 40
        private const val UNDOS = 50

        /** About what they are in the full size, as the preview takes half of the screen. */
        const val ZOOM = 2f
        private const val FILLED = 0.8f

        /** Enough for a full screen, and few enough for each move of a finger. */
        private const val TRIES = 24

        // In layout units.
        private const val SNAP = 1.5f
        private const val LARGEST = 45f
        private const val STEP = 2f

        /** In pixels. Side by side isn't on top of each other, whatever the rounding says. */
        private const val TOUCHING = 0.1f
    }
}

/** One of the selected buttons, with its number of [Editor.numbers]. */
data class Member(val action: Action, val number: Int?)
