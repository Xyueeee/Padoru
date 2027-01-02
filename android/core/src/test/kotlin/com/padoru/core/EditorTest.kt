package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorTest {
    private val phone = Area(2340f, 1080f)
    private val unit = 10.8f
    private val smallest = 45f
    private fun editor(start: Profile = Presets.STANDARD, area: Area = phone) = Editor(start, area, LightsSize(28f * unit, 15f * unit), smallest)

    private fun press(button: Button): Action = Action.Press(button)
    private val abxy = setOf(press(Button.A), press(Button.B), press(Button.X), press(Button.Y))
    private fun Editor.at(action: Action) = controls.first { it.action == action }
    private val Editor.chosen get() = selected.map { controls[it].action }.toSet()
    private fun Editor.tap(action: Action) = at(action).let { tap(it.cx, it.cy) }
    private fun Editor.move(dx: Float, dy: Float) { drag(dx, dy); release() }
    private fun Editor.only(action: Action) { tap(0f, phone.height / 2); tap(action); if (selected.size > 1) tap(action) }
    private fun Editor.none() = tap(0f, phone.height / 2)

    /** As with the group button: on, a tap on each, and done. */
    private fun Editor.groupOf(vararg all: Action) { none(); startGroup(); for (one in all) tap(one); finishGroup() }
    private fun near(a: Float, b: Float, by: Float = 0.05f) = assertEquals(a, b, by)

    @Test fun `the first tap takes the group, the second only that one`() {
        val e = editor()
        assertTrue(e.selected.isEmpty())
        e.tap(press(Button.A))
        assertEquals(abxy, e.chosen)
        e.tap(press(Button.B))
        assertEquals(setOf(press(Button.B)), e.chosen)
        e.tap(press(Button.B))
        assertEquals("stays", setOf(press(Button.B)), e.chosen)
        e.tap(press(Button.X))
        assertEquals("another of the same group", setOf(press(Button.X)), e.chosen)
        e.tap(Action.DirectionPad)
        assertEquals(setOf<Action>(Action.DirectionPad), e.chosen)
        e.tap(phone.width / 2, phone.height * 0.9f)
        assertTrue("beside them: nothing", e.selected.isEmpty())
    }

    @Test fun `who belongs together`() {
        val e = editor()
        val groups = listOf(
            setOf(press(Button.LB), Action.Trigger(left = true)), setOf(press(Button.RB), Action.Trigger(left = false)),
            setOf(press(Button.BACK), press(Button.GUIDE), press(Button.START)),
            setOf(Action.Stick(left = true)), setOf(Action.Stick(left = false)), setOf(press(Button.LS)), setOf(press(Button.RS)),
        )
        for (group in groups) {
            e.tap(0f, phone.height / 2)
            e.tap(group.first())
            assertEquals(group, e.chosen)
        }
    }

    @Test fun `a group keeps its shape when it's moved, also on other screens`() {
        val e = editor()
        e.tap(press(Button.A))
        val before = abxy.associateWith { e.at(it) }
        e.move(-700f, 33f)
        val (dx, dy) = e.at(press(Button.A)).let { it.cx - before.getValue(it.action).cx to it.cy - before.getValue(it.action).cy }
        near(-700f, dx, 20f)
        for (a in abxy) { near(before.getValue(a).cx + dx, e.at(a).cx); near(before.getValue(a).cy + dy, e.at(a).cy); near(before.getValue(a).halfWidth, e.at(a).halfWidth) }
        assertEquals("one edge for all", 1, e.profile.items.filter { it.action in abxy }.map { it.place.anchor }.toSet().size)
        for ((w, h) in listOf(1280f to 720f, 3120f to 1440f, 2560f to 1600f)) {
            val u = Profile.unit(w, h)
            val there = e.profile.layout(0f, 0f, w, h).controls.associateBy { it.action }
            for (a in abxy) near((e.at(a).cx - e.at(press(Button.A)).cx) / unit, (there.getValue(a).cx - there.getValue(press(Button.A)).cx) / u)
        }
        assertEquals("the others stay", Presets.STANDARD.items.filter { it.action !in abxy }, e.profile.items.filter { it.action !in abxy })
    }

    @Test fun `a group is resized as one`() {
        val e = editor()
        e.tap(press(Button.A))
        val before = abxy.associateWith { e.at(it) }
        e.resize(1.1f)
        e.resize(1.1f)
        e.release()
        fun gap(all: Map<Action, Control>) = all.getValue(press(Button.B)).cx - all.getValue(press(Button.X)).cx
        for (a in abxy) near(before.getValue(a).halfWidth * 1.21f, e.at(a).halfWidth)
        near(gap(before) * 1.21f, gap(abxy.associateWith { e.at(it) }))
        e.undo()
        assertEquals("both steps of one pull are undone together", Presets.STANDARD, e.profile)
    }

    @Test fun `it can't get too small for a finger, or larger than the screen`() {
        for (action in Presets.STANDARD.items.map { it.action }) for (factor in listOf(0.01f, 100f)) {
            val e = editor()
            e.tap(action)
            e.resize(factor)
            e.release()
            for (a in e.chosen) {
                val c = e.at(a)
                assertTrue("$a x $factor: ${c.halfHeight}", minOf(c.halfWidth, c.halfHeight) >= smallest - 0.01f)
                assertTrue("$a x $factor", c.cx - c.halfWidth >= -0.01f && c.cx + c.halfWidth <= phone.width + 0.01f && c.cy - c.halfHeight >= -0.01f && c.cy + c.halfHeight <= phone.height + 0.01f)
            }
        }
    }

    @Test fun `nothing leaves the screen, and the group stops as one`() {
        for ((dx, dy) in listOf(5000f to 0f, -5000f to 0f, 0f to 5000f, 5000f to 5000f, -5000f to 5000f)) for (action in Presets.STANDARD.items.map { it.action }) {
            val e = editor()
            e.tap(action)
            val before = e.chosen.associateWith { e.at(it) }
            e.move(dx, dy)
            val first = e.chosen.first()
            for (a in e.chosen) {
                val c = e.at(a)
                assertTrue("$a by $dx, $dy", c.cx - c.halfWidth >= -0.01f && c.cx + c.halfWidth <= phone.width + 0.01f && c.cy - c.halfHeight >= -0.01f && c.cy + c.halfHeight <= phone.height + 0.01f)
                near(before.getValue(a).cx - before.getValue(first).cx, c.cx - e.at(first).cx)
            }
        }
    }

    @Test fun `buttons can go next to the camera, but the ready-made layouts don't`() {
        val area = Area(2340f, 1080f, before = 100f)
        val e = editor(area = area)
        assertEquals(Presets.STANDARD.layout(0f, 0f, 2340f, 1080f).controls, e.controls.toList())
        e.only(Action.Stick(left = true))
        e.move(-900f, 0f)
        near(-100f, e.at(Action.Stick(left = true)).let { it.cx - it.halfWidth })
        assertEquals(e.at(Action.Stick(left = true)), e.profile.layout(0f, 0f, 2340f, 1080f, before = 100f).controls.single { it.action == Action.Stick(left = true) })
        near(0f, e.profile.layout(0f, 0f, 2340f, 1080f).controls.single { it.action == Action.Stick(left = true) }.let { it.cx - it.halfWidth })
    }

    @Test fun `it snaps to the middle of another one, with a line, and lets go again`() {
        val e = editor()
        e.only(press(Button.LS))
        val stick = e.at(Action.Stick(left = true))
        val start = e.at(press(Button.LS))
        e.drag(stick.cx - start.cx + 6f, 0f)
        near(stick.cx, e.at(press(Button.LS)).cx)
        near(stick.cx, e.guideX!!)
        repeat(12) { e.drag(4f, 0f) }
        near(stick.cx + 54f, e.at(press(Button.LS)).cx, 17f)
        assertNotEquals(stick.cx, e.at(press(Button.LS)).cx)
        e.release()
        assertNull(e.guideX)
        assertNull(e.guideY)
    }

    @Test fun `nothing covers the lights, and it slides along them`() {
        val e = editor()
        e.only(press(Button.GUIDE))
        e.move(0f, -900f)
        val home = e.at(press(Button.GUIDE))
        assertTrue("${home.cy - home.halfHeight}", home.cy - home.halfHeight >= 30f * unit - 0.01f)
        e.only(Action.DirectionPad)
        e.drag(500f, -700f)
        e.drag(100f, 0f)
        e.release()
        val pad = e.at(Action.DirectionPad)
        assertTrue("$pad", pad.cy - pad.halfHeight >= 30f * unit - 0.01f || pad.cx + pad.halfWidth <= e.lights.cx - 28f * unit + 0.01f || pad.cy > 20 * unit)
    }

    @Test fun `the lights can be moved, but not onto a button, and never hidden`() {
        val e = editor()
        assertNull(e.profile.lights)
        e.tap(e.lights.cx, e.lights.cy)
        assertTrue(e.areLightsSelected)
        assertTrue(e.selected.isEmpty())
        e.drag(0f, 800f)
        e.release()
        assertNotNull(e.profile.lights)
        for (c in e.controls) assertFalse("${c.action}", Math.abs(c.cx - e.lights.cx) < c.halfWidth * 0.7f + 28 * unit && Math.abs(c.cy - e.lights.cy) < c.halfHeight * 0.7f + 15 * unit)
        val before = e.profile
        e.remove()
        assertEquals(before, e.profile)
        e.undo()
        assertNull(e.profile.lights)
    }

    @Test fun `undo and redo`() {
        val e = editor(Presets.STANDARD.copy(id = "a", name = "Mine"))
        assertFalse(e.canUndo || e.canRedo)
        e.only(Action.DirectionPad)
        repeat(60) { e.move(if (it % 2 == 0) 90f else -60f, 0f) }
        val end = e.profile
        var n = 0
        while (e.canUndo) { e.undo(); n++ }
        assertEquals(50, n)
        repeat(50) { e.redo() }
        assertEquals(end, e.profile)
        assertFalse(e.canRedo)
        e.undo()
        e.move(50f, 0f)
        assertFalse("a new change ends redo", e.canRedo)
    }

    @Test fun `without a change, nothing is stored or undone`() {
        val e = editor()
        e.tap(press(Button.A))
        e.release()
        e.move(0f, 0f)
        e.resize(1f)
        e.release()
        assertEquals(Presets.STANDARD, e.profile)
        assertFalse(e.canUndo)
        for (preset in Preset.entries) assertEquals(Presets.of(preset), editor(Presets.of(preset)).profile)
    }

    @Test fun `a profile made for another screen can still be moved off the lights`() {
        val onIt = Presets.STANDARD.copy(items = Presets.STANDARD.items.map { if (it.action == press(Button.GUIDE)) it.copy(place = it.place.copy(y = 12f)) else it })
        val e = editor(onIt)
        val home = e.at(press(Button.GUIDE))
        e.only(press(Button.GUIDE))
        e.move(0f, 800f)
        assertTrue(e.at(press(Button.GUIDE)).cy > home.cy + 300f)
    }

    @Test fun `sliding between A, B, X and Y still works after moving them`() {
        val e = editor()
        e.tap(press(Button.A))
        e.move(-600f, 100f)
        val mapper = TouchMapper(PadLayout(e.controls.toList()))
        e.at(press(Button.A)).let { mapper.down(0, it.cx, it.cy) }
        assertEquals(setOf(Button.A), mapper.state.buttons)
        e.at(press(Button.B)).let { mapper.move(0, it.cx, it.cy) }
        assertEquals(setOf(Button.B), mapper.state.buttons)
    }

    @Test fun `a D-pad can be used as a joystick, a stick as a D-pad, and nothing else can`() {
        val e = editor()
        assertNull(e.steering)
        e.tap(press(Button.A))
        assertNull(e.steering)
        e.steer(Steering.CROSS)
        assertEquals(Presets.STANDARD, e.profile)
        for ((action, own, other) in listOf(Triple(Action.DirectionPad, Steering.CROSS, Steering.STICK), Triple(Action.Stick(left = false), Steering.STICK, Steering.CROSS))) {
            e.tap(action)
            assertEquals(own, e.steering)
            e.steer(other)
            assertEquals(other, e.steering)
            assertEquals(other, e.at(action).steering)
            e.steer(own)
            assertEquals("as if never changed", Presets.STANDARD, e.profile)
            e.undo()
            assertEquals(other, e.steering)
            e.undo()
            assertEquals(Presets.STANDARD, e.profile)
        }
    }

    @Test fun `the lights go to the closest free place when a button is in the way`() {
        val e = editor()
        e.only(press(Button.LS))
        e.move(phone.width / 2 - e.at(press(Button.LS)).cx, 560f - e.at(press(Button.LS)).cy)
        val button = e.at(press(Button.LS))
        e.tap(e.lights.cx, e.lights.cy)
        // Almost below it.
        e.move(0f, button.cy + button.halfHeight + e.lights.halfHeight - 20f - e.lights.cy)
        near(button.cy + button.halfHeight, e.lights.cy - e.lights.halfHeight, 1f)
        near(phone.width / 2, e.lights.cx, 1f)
    }

    @Test fun `a button dropped on the lights ends up beside them`() {
        val e = editor()
        e.only(press(Button.RS))
        val (wantedX, wantedY) = e.lights.cx + 20 * unit to e.lights.cy
        e.at(press(Button.RS)).let { e.move(wantedX - it.cx, wantedY - it.cy) }
        val c = e.at(press(Button.RS))
        assertTrue("$c", c.cx - c.halfWidth >= e.lights.cx + e.lights.halfWidth - 1f)
        assertTrue("$c", Math.abs(c.cy - wantedY) < 20 && c.cx < wantedX + 20 * unit)
    }

    @Test fun `sliding between a trigger and its shoulder button still works after moving them`() {
        for (left in listOf(true, false)) {
            val e = editor()
            val (trigger, shoulder) = Action.Trigger(left) to if (left) Button.LB else Button.RB
            e.tap(trigger)
            e.move(0f, 300f)
            val mapper = TouchMapper(PadLayout(e.controls.toList()))
            e.at(trigger).let { mapper.down(0, it.cx, it.cy) }
            assertEquals(1f, if (left) mapper.state.leftTrigger else mapper.state.rightTrigger)
            e.at(press(shoulder)).let { mapper.move(0, it.cx, it.cy) }
            assertEquals(GamepadState(buttons = setOf(shoulder)), mapper.state)
        }
    }

    private val a = press(Button.A)
    private fun Editor.count(action: Action) = controls.count { it.action == action }
    private fun Editor.overlaps(one: Control) = controls.count { it !== one && it != one && Math.hypot((it.cx - one.cx).toDouble(), (it.cy - one.cy).toDouble()) < it.halfHeight + one.halfHeight }

    @Test fun `another A can be added, goes where there's room, and works like the first`() {
        val e = editor()
        e.add(listOf(a))
        assertEquals(2, e.count(a))
        assertEquals(setOf<Action>(a), e.chosen)
        assertEquals("only the new one", setOf(e.controls.lastIndex), e.selected)
        val new = e.controls.last()
        assertEquals(0, e.overlaps(new))
        assertEquals("as large as usual", e.at(a).halfWidth, new.halfWidth)
        val mapper = TouchMapper(PadLayout(e.controls))
        mapper.down(0, new.cx, new.cy)
        assertEquals(setOf(Button.A), mapper.state.buttons)
        mapper.down(1, e.at(a).cx, e.at(a).cy)
        mapper.up(0)
        assertEquals("the other is still held", setOf(Button.A), mapper.state.buttons)
        e.undo()
        assertEquals(Presets.STANDARD, e.profile)
        assertTrue(e.selected.isEmpty())
    }

    @Test fun `a whole second A, B, X and Y comes as a group of its own`() {
        val e = editor()
        e.add(abxy.toList())
        assertEquals(4, e.selected.size)
        val new = e.selected
        e.move(-60f, 0f)
        e.tap(0f, phone.height / 2)
        e.controls[new.first()].let { e.tap(it.cx, it.cy) }
        assertEquals("without the first four", new, e.selected)
    }

    @Test fun `everything can be added, and there's an end to it`() {
        val e = editor(Presets.STANDARD.copy(items = emptyList()))
        for (item in Presets.STANDARD.items) { e.add(listOf(item.action)); assertEquals(setOf(item.action), e.chosen) }
        repeat(Editor.MOST) { e.add(listOf(a)) }
        assertEquals(Editor.MOST, e.controls.size)
        assertFalse(e.canAdd)
    }

    @Test fun `removing takes only what's selected`() {
        val e = editor()
        e.only(a)
        e.remove()
        assertEquals(0, e.count(a))
        assertEquals(Presets.STANDARD.items.filter { it.action != a }, e.profile.items)
        assertTrue(e.selected.isEmpty())
        e.undo()
        assertEquals(Presets.STANDARD, e.profile)
    }

    @Test fun `duplicating keeps size and group, and selects the new ones`() {
        val e = editor()
        e.tap(a)
        e.duplicate()
        assertEquals(2, e.count(a))
        assertEquals(abxy, e.chosen)
        val (old, new) = e.controls.filter { it.action == a }
        assertEquals(old.halfWidth, new.halfWidth)
        assertTrue(old.cx != new.cx || old.cy != new.cy)
        val groups = e.profile.items.filter { it.action == a }.map { it.groups }
        assertNotEquals(groups[0], groups[1])
    }

    @Test fun `several are selected one after the other, and grouped`() {
        val e = editor()
        val (pad, l3) = Action.DirectionPad to press(Button.LS)
        e.tap(pad)
        e.startGroup()
        e.tap(l3)
        e.tap(a)
        assertEquals("a group comes as a whole", abxy + pad + l3, e.chosen)
        for (one in abxy) { e.tap(one); assertFalse("but one can go", one in e.chosen) }
        assertEquals(setOf(pad, l3), e.chosen)
        assertTrue(e.canGroup)
        assertFalse(e.isOneGroup)
        e.finishGroup()
        assertTrue(e.isOneGroup)
        assertFalse(e.canGroup)
        e.tap(0f, phone.height / 2)
        e.tap(l3)
        assertEquals("found again as a group", setOf(pad, l3), e.chosen)
        e.ungroup()
        e.tap(0f, phone.height / 2)
        e.tap(l3)
        assertEquals(setOf<Action>(l3), e.chosen)
    }

    private val l3 = press(Button.LS)
    private val pad: Action = Action.DirectionPad

    @Test fun `the group button takes one out of the group that was selected, or adds one`() {
        val e = editor()
        e.tap(press(Button.A))
        e.startGroup()
        e.tap(press(Button.Y))
        e.tap(l3)
        assertEquals("nothing is changed yet", Presets.STANDARD, e.profile)
        e.finishGroup()
        assertFalse(e.isGrouping)
        val now = abxy - press(Button.Y) + l3
        assertEquals(now, e.chosen)
        assertEquals("it isn't those four anymore", "Group 1", e.groupName)
        e.only(press(Button.Y))
        assertEquals(setOf(press(Button.Y)), e.chosen)
        assertEquals("no second group around the first", 1, e.profile.items.single { it.action == l3 }.groups.size)
        e.undo()
        assertEquals(Presets.STANDARD, e.profile)
    }

    @Test fun `adding to a group makes a new one around it, with a name of its own`() {
        val e = editor()
        e.tap(press(Button.A)); e.startGroup(); e.tap(l3); e.finishGroup()
        assertEquals(abxy + l3, e.chosen)
        assertEquals("Group 1", e.groupName)
        e.tap(press(Button.A))
        assertEquals("the first one is still in it", abxy, e.chosen)
        assertEquals("Action buttons", e.groupName)
    }

    @Test fun `a group made by hand never gets a name that a template has`() {
        val e = editor()
        e.tap(press(Button.A)); e.ungroup()
        e.groupOf(*abxy.toTypedArray())
        assertEquals("Group 1", e.groupName)
    }

    @Test fun `changing a group leaves those around it and in it alone`() {
        val e = editor()
        e.groupOf(press(Button.A), pad)
        assertEquals("Group 1", e.groupName)
        e.none(); e.tap(press(Button.A)); e.tap(press(Button.A))
        assertEquals("the one in it", "Action buttons", e.groupName)
        e.startGroup(); e.tap(press(Button.Y)); e.tap(l3); e.finishGroup()
        e.none(); e.tap(press(Button.Y))
        assertEquals("Y only left the inner one, and L3 is in both", abxy + pad + l3, e.chosen)
        e.tap(press(Button.A))
        assertEquals(abxy - press(Button.Y) + l3, e.chosen)
    }

    @Test fun `a new group starts empty while everything is selected`() {
        val e = editor()
        e.selectAll(); e.startGroup()
        assertTrue(e.selected.isEmpty())
        e.tap(l3); e.tap(pad); e.finishGroup()
        assertEquals(setOf(l3, pad), e.chosen)
    }

    @Test fun `a group of one is none, and giving up changes nothing`() {
        val e = editor()
        e.tap(press(Button.LB))
        e.startGroup(); e.tap(press(Button.LB)); e.finishGroup()
        for (action in listOf(press(Button.LB), Action.Trigger(left = true))) assertEquals(emptyList<Int>(), e.profile.items.single { it.action == action }.groups)
        assertFalse("its name is gone too", "Left shoulder" in e.profile.groupNames.values)
        val before = e.profile
        e.tap(press(Button.A)); e.startGroup(); e.tap(press(Button.A)); e.stopGroup()
        assertEquals(before, e.profile)
        e.startGroup(); e.undo()
        assertFalse(e.isGrouping)
    }

    @Test fun `the connection icons are there once, and can only be moved`() {
        for (preset in Preset.entries) {
            val e = editor(Presets.of(preset))
            e.tap(e.lights.cx, e.lights.cy)
            assertTrue("$preset", e.areLightsSelected)
            e.remove(); e.duplicate(); e.group(); e.resize(2f); e.release()
            assertEquals("$preset", Presets.of(preset), e.profile)
            e.selectAll(); e.remove()
            assertTrue("$preset keeps them without buttons", e.profile.items.isEmpty() && e.lights.halfWidth > 0)
        }
    }

    @Test fun `the editor's name is at the bottom, next to the buttons there`() {
        val (halfWidth, height) = 14f * unit to 7f * unit
        assertEquals(phone.width / 2, editor().roomBelow(halfWidth, height))
        for (preset in Preset.entries) {
            val e = editor(Presets.of(preset))
            val x = e.roomBelow(halfWidth, height)
            assertTrue("$preset", e.controls.none { it.cy + it.halfHeight > phone.height - height && kotlin.math.abs(it.cx - x) < it.halfWidth + halfWidth })
            assertTrue("$preset", x in halfWidth..phone.width - halfWidth)
        }
        val full = Presets.STANDARD.copy(items = List(16) { Item(press(Button.A), Place(Anchor.LEFT, 15f * it, 90f, 10f, 10f, true)) })
        assertEquals("no room", phone.width / 2, editor(full).roomBelow(halfWidth, height))
    }

    @Test fun `groups have names, and new ones are counted in each layout`() {
        val e = editor()
        assertEquals(listOf("Action buttons", "Left shoulder", "Right shoulder", "Menu buttons"), e.profile.groupNames.toSortedMap().values.toList())
        for ((name, one) in listOf("Group 1" to l3, "Group 2" to press(Button.RS))) {
            e.tap(0f, phone.height / 2); e.startGroup(); e.tap(one); e.tap(if (one == l3) pad else Action.Stick(left = false)); e.finishGroup()
            assertEquals(name, e.groupName)
        }
        e.renameGroup("  Aim  ")
        assertEquals("Aim", e.groupName)
        e.renameGroup(" ")
        assertEquals("Aim", e.groupName)
        e.undo()
        assertEquals("Group 2", e.groupName)
        e.add(abxy.toList())
        assertEquals("Action buttons 2", e.groupName)
        e.only(press(Button.A))
        assertNull("not for one button", e.groupName)
        e.rename("Mine")
        assertEquals("Mine", e.profile.name)
    }

    @Test fun `a frame selects what's in it, and can add to what was selected`() {
        val e = editor()
        val y = e.at(press(Button.Y))
        e.selectIn(y.cx - 30, y.cy - 30, y.cx + 30, y.cy + 30)
        assertEquals(setOf(press(Button.Y)), e.chosen)
        e.selectIn(e.at(press(Button.X)).cx - 1, y.cy - 1, e.at(press(Button.B)).cx + 1, e.at(a).cy + 1, also = setOf(0))
        assertEquals(abxy + Presets.STANDARD.items[0].action, e.chosen)
        e.selectIn(phone.width, phone.height, 0f, 0f)
        assertEquals("also pulled from below", e.controls.indices.toSet(), e.selected)
        e.selectIn(0f, 0f, 1f, 1f)
        assertTrue(e.selected.isEmpty())
    }

    @Test fun `a group can be in a group, and each tap goes one further in`() {
        val e = editor()
        val (pad, l3) = Action.DirectionPad to press(Button.LS)
        e.groupOf(a, pad)
        e.groupOf(a, l3)
        e.tap(0f, phone.height / 2)
        for (wanted in listOf(abxy + pad + l3, abxy + pad, abxy, setOf(a), setOf(a))) { e.tap(a); assertEquals(wanted, e.chosen) }
        e.tap(0f, phone.height / 2)
        e.tap(a)
        val gap = e.at(press(Button.B)).cx - e.at(pad).cx
        e.resize(0.9f)
        e.release()
        near(gap * 0.9f, e.at(press(Button.B)).cx - e.at(pad).cx, 0.2f)
        e.undo()
        e.ungroup()
        e.tap(0f, phone.height / 2)
        e.tap(a)
        assertEquals("only the largest is gone", abxy + pad, e.chosen)
        e.duplicate()
        assertEquals(abxy + pad, e.chosen)
        e.tap(e.controls.last { it.action == a }.cx, e.controls.last { it.action == a }.cy)
        assertEquals("the new ones have it too", abxy, e.chosen)
    }

    @Test fun `everything can be one group, with the others in it`() {
        val e = editor()
        e.selectAll()
        e.group()
        e.tap(a)
        assertEquals("selected before, so this goes in", abxy, e.chosen)
        e.tap(0f, phone.height / 2)
        e.tap(a)
        assertTrue(e.isAllSelected)
        e.resize(0.9f)
        e.release()
        assertEquals("each side keeps its edge", Presets.STANDARD.items.map { it.place.anchor }, e.profile.items.map { it.place.anchor })
        e.ungroup()
        e.tap(0f, phone.height / 2)
        e.tap(a)
        assertEquals(abxy, e.chosen)
    }

    @Test fun `grouping a part of a group takes it out, unless the new one is inside`() {
        val e = editor()
        e.only(a)
        e.startGroup()
        e.tap(press(Button.B))
        e.finishGroup()
        e.tap(0f, phone.height / 2)
        for (wanted in listOf(abxy, setOf(a, press(Button.B)), setOf(a))) { e.tap(a); assertEquals(wanted, e.chosen) }
        e.startGroup()
        e.tap(press(Button.LS))
        e.finishGroup()
        e.tap(0f, phone.height / 2)
        e.tap(a)
        assertEquals(setOf(a, press(Button.LS)), e.chosen)
        e.tap(0f, phone.height / 2)
        e.tap(press(Button.X))
        assertEquals(abxy - a, e.chosen)
    }

    @Test fun `everything is resized evenly, from the lower corners`() {
        for (area in listOf(phone, Area(2560f, 1600f))) {
            val e = editor(area = area)
            e.selectAll()
            val before = e.controls
            e.resize(0.9f)
            e.release()
            for ((old, new) in before.zip(e.controls)) near(old.halfWidth * 0.9f, new.halfWidth)
            for (side in listOf(Anchor.LEFT, Anchor.RIGHT)) {
                val these = Presets.STANDARD.items.indices.filter { Presets.STANDARD.items[it].place.anchor == side }
                for (i in these) for (j in these) {
                    near((before[i].cx - before[j].cx) * 0.9f, e.controls[i].cx - e.controls[j].cx, 0.2f)
                    near((before[i].cy - before[j].cy) * 0.9f, e.controls[i].cy - e.controls[j].cy, 0.2f)
                }
            }
            near(before.minOf { it.cx - it.halfWidth }, e.controls.minOf { it.cx - it.halfWidth }, 0.2f)
            near(before.maxOf { it.cx + it.halfWidth }, e.controls.maxOf { it.cx + it.halfWidth }, 0.2f)
            near(before.maxOf { it.cy + it.halfHeight }, e.controls.maxOf { it.cy + it.halfHeight }, 0.2f)
            e.undo()
            assertEquals(Presets.STANDARD, e.profile)
            e.selectAll()
            e.resize(1.15f)
            e.release()
            for (c in e.controls) assertTrue("$c", c.cx - c.halfWidth >= -0.1f && c.cx + c.halfWidth <= area.width + 0.1f && c.cy - c.halfHeight >= -0.1f && c.cy + c.halfHeight <= area.height + 0.1f)
            assertTrue(e.at(a).halfWidth > before.first { it.action == a }.halfWidth * 1.05f)
        }
    }

    @Test fun `a control keeps its proportions, however it's resized`() {
        for (preset in Preset.entries) for (i in Presets.of(preset).items.indices) for (factor in listOf(0.3f, 0.8f, 1.3f, 5f)) {
            val e = editor(Presets.of(preset))
            val old = e.controls[i]
            e.tap(old.cx, old.cy)
            e.resize(factor)
            e.release()
            val new = e.controls[i]
            near(old.halfWidth / old.halfHeight, new.halfWidth / new.halfHeight, 0.01f)
        }
    }

    @Test fun `everything can be moved together`() {
        val e = editor(Presets.of(Preset.TABLET), Area(2560f, 1600f))
        e.selectAll()
        val before = e.controls
        e.drag(0f, -200f)
        e.release()
        val moved = before.zip(e.controls).map { (old, new) -> new.cy - old.cy }
        assertTrue("$moved", moved.all { it < -100 } && moved.max() - moved.min() < 0.1f)
    }

    @Test fun `a drag takes what's under the finger, or what's selected around it`() {
        val e = editor()
        val (x, y) = e.at(press(Button.Y)).cx to e.at(press(Button.X)).cy
        assertFalse("nothing there", e.grab(phone.width / 2, phone.height * 0.9f))
        assertTrue(e.grab(e.at(a).cx, e.at(a).cy))
        assertEquals(abxy, e.chosen)
        assertTrue("between them", e.grab(x, y))
        assertEquals(abxy, e.chosen)
        assertTrue(e.grab(e.at(Action.DirectionPad).cx, e.at(Action.DirectionPad).cy))
        assertEquals(setOf<Action>(Action.DirectionPad), e.chosen)
        e.selectAll()
        assertTrue(e.grab(e.at(a).cx, e.at(a).cy))
        assertTrue("still everything", e.isAllSelected)
        assertTrue(e.grab(e.lights.cx, e.lights.cy))
        assertTrue(e.areLightsSelected)
    }

    @Test fun `the tools find a place where they cover nothing`() {
        val e = editor()
        val (w, h) = 395f to 200f
        val (x, y) = e.roomFor(w, h)
        for (c in e.controls + e.lights) assertTrue("$c and $x, $y", Math.abs(c.cx - x) >= c.halfWidth + w - 0.1f || Math.abs(c.cy - y) >= c.halfHeight + h - 0.1f)
        e.add(abxy.toList())
        val (x2, y2) = e.roomFor(w, h)
        for (c in e.selected.map { e.controls[it] }) assertTrue("rather on others than on new ones", Math.abs(c.cx - x2) >= c.halfWidth + w - 0.1f || Math.abs(c.cy - y2) >= c.halfHeight + h - 0.1f)
        assertEquals("larger than the screen", phone.width / 2, e.roomFor(5000f, 5000f).first)
    }

    @Test fun `the preview has only what's selected, in the middle, in its shape and never cut off`() {
        for (area in listOf(phone, Area(2560f, 1600f))) {
            val e = editor(area = area)
            assertEquals("nothing selected: everything", e.profile, e.preview)
            fun shown() = e.preview.layout(0f, 0f, area.width, area.height).controls
            for (action in listOf(press(Button.A), Action.DirectionPad, press(Button.LB))) {
                e.tap(0f, area.height / 2)
                e.tap(action)
                val before = e.selected.map { e.controls[it] }
                val all = shown()
                assertEquals(e.chosen, all.map { it.action }.toSet())
                near(area.width / 2, (all.minOf { it.cx - it.halfWidth } + all.maxOf { it.cx + it.halfWidth }) / 2, 1f)
                near(area.height / 2, (all.minOf { it.cy - it.halfHeight } + all.maxOf { it.cy + it.halfHeight }) / 2, 1f)
                near(before.first().halfWidth / before.last().cx.minus(before.first().cx).let { if (it == 0f) 1f else it }, all.first().halfWidth / all.last().cx.minus(all.first().cx).let { if (it == 0f) 2f else it })
                assertTrue(all.all { it.cx - it.halfWidth >= 0 && it.cx + it.halfWidth <= area.width && it.cy - it.halfHeight >= 0 && it.cy + it.halfHeight <= area.height })
            }
            e.selectAll()
            assertEquals(e.profile, e.preview)
        }
    }

    @Test fun `an empty one can be filled`() {
        val e = editor(Presets.of(Preset.EMPTY))
        e.selectAll()
        assertFalse(e.isAllSelected)
        assertEquals(e.profile, e.preview)
        e.add(listOf(press(Button.A)))
        assertEquals(setOf(press(Button.A)), e.chosen)
    }

    @Test fun `a draft is one step`() {
        val e = editor()
        val draft = Presets.STANDARD.copy(items = Presets.STANDARD.items.filter { it.action != l3 })
        e.replace(draft)
        assertEquals(draft, e.profile)
        e.undo()
        assertEquals(Presets.STANDARD, e.profile)
    }

    @Test fun `each trigger can be linear towards any edge, and nothing else can`() {
        val e = editor()
        assertFalse(e.isTrigger)
        e.only(press(Button.LB))
        assertFalse(e.isTrigger)
        e.pull(Edge.TOP)
        assertEquals(Presets.STANDARD, e.profile)
        e.only(Action.Trigger(left = true))
        assertTrue(e.isTrigger)
        assertNull(e.full)
        for (edge in Edge.entries) {
            e.pull(edge)
            assertEquals(edge, e.full)
            assertEquals(edge, e.at(Action.Trigger(left = true)).full)
            assertNull("only this one", e.at(Action.Trigger(left = false)).full)
        }
        assertEquals("the preview has it", Edge.RIGHT, e.preview.items.single().full)
        e.duplicate()
        assertEquals("a copy has it", Edge.RIGHT, e.full)
        e.undo()
        e.only(Action.Trigger(left = true))
        e.pull(null)
        assertEquals("as if never changed", Presets.STANDARD, e.profile)
        e.undo()
        assertEquals(Edge.RIGHT, e.at(Action.Trigger(left = true)).full)
    }

    /** They're a bit below the edge at first, but nothing there is kept free. */
    @Test fun `there's no lost room above the lights`() {
        val e = Editor(Presets.STANDARD, phone, LightsSize(28f * unit, 9f * unit, top = 7f * unit), smallest)
        near(16f * unit, e.lights.cy)
        e.tap(e.lights.cx, e.lights.cy)
        e.move(0f, -50f * unit)
        near(9f * unit, e.lights.cy)
        e.undo()
        near(16f * unit, e.lights.cy)
        e.only(press(Button.LS))
        val button = e.at(press(Button.LS))
        val small = smallest / button.halfHeight
        e.resize(small)
        e.release()
        e.move(phone.width / 2 - e.at(press(Button.LS)).cx + 20f * unit, -phone.height)
        assertTrue("beside or above, as it wants", e.at(press(Button.LS)).cy < 9f * unit)
    }

    @Test fun `how a press feels is set for everything that's selected`() {
        val e = editor()
        assertFalse(e.hasPress)
        e.only(press(Button.A))
        assertTrue(e.hasPress)
        assertEquals("as the layout says", setOf<Strength?>(null), e.press)
        e.feelPress(Strength.STRONG)
        assertEquals(setOf<Strength?>(Strength.STRONG), e.press)
        e.none()
        e.tap(press(Button.A))
        assertEquals(abxy, e.chosen)
        assertEquals("they differ", setOf(Strength.STRONG, null), e.press)
        e.feelPress(Strength.OFF)
        assertEquals(setOf<Strength?>(Strength.OFF), e.press)
        e.undo()
        assertEquals("as one step", Strength.STRONG, e.at(press(Button.A)).press)
        e.only(Action.Stick(left = true))
        assertFalse("a joystick has no press", e.hasPress)
        e.steer(Steering.CROSS)
        assertTrue(e.hasPress)
    }

    @Test fun `vibration is as the layout says, or as a button says itself`() {
        val e = editor()
        e.only(Action.Trigger(left = true))
        e.pull(Edge.TOP)
        e.only(press(Button.X))
        e.feelPress(Strength.STRONG)
        e.only(press(Button.Y))
        e.feelPress(Strength.OFF)
        fun felt() = listOf(Button.A, Button.X, Button.Y).map { e.at(press(it)).press } + e.at(Action.Trigger(left = true)).end
        assertEquals(listOf(Strength.MEDIUM, Strength.STRONG, Strength.OFF, Strength.MEDIUM), felt())
        e.layoutPress(Strength.OFF)
        assertEquals(listOf(Strength.OFF, Strength.STRONG, Strength.OFF, Strength.OFF), felt())
        e.layoutPress(Strength.LIGHT)
        assertEquals(listOf(Strength.LIGHT, Strength.STRONG, Strength.OFF, Strength.LIGHT), felt())
        e.feelPress(null)
        assertEquals("back to the default", Strength.LIGHT, e.at(press(Button.Y)).press)
        e.add(listOf(press(Button.X)))
        assertEquals("a new one too", setOf<Strength?>(null), e.press)
    }

    @Test fun `only linear triggers have an end to feel`() {
        val e = editor()
        e.only(Action.Trigger(left = true))
        assertFalse(e.hasEnd)
        e.pull(Edge.TOP)
        assertTrue(e.hasEnd)
        e.feelEnd(Strength.LIGHT)
        assertEquals(setOf<Strength?>(Strength.LIGHT), e.end)
        assertEquals("the press stays as it was", setOf<Strength?>(null), e.press)
        e.selectAll()
        assertFalse("not together with others", e.hasEnd)
    }

    @Test fun `game rumble belongs to the layout`() {
        val e = editor()
        e.rumble(Rumble(RumbleStyle.PULSES, Strength.LIGHT))
        assertEquals(Rumble(RumbleStyle.PULSES, Strength.LIGHT), e.profile.rumble)
        e.undo()
        assertEquals(Presets.STANDARD, e.profile)
    }

    @Test fun `what could be added is shown large and in the middle, and nothing changes yet`() {
        val e = editor()
        for (actions in listOf(listOf(Action.Trigger(left = false)), abxy.toList())) {
            val shown = e.previewOf(actions).layout(0f, 0f, phone.width, phone.height).controls
            assertEquals(actions, shown.map { it.action })
            near(phone.width / 2, (shown.minOf { it.cx - it.halfWidth } + shown.maxOf { it.cx + it.halfWidth }) / 2, 0.5f)
            near(phone.height / 2, (shown.minOf { it.cy - it.halfHeight } + shown.maxOf { it.cy + it.halfHeight }) / 2, 0.5f)
            assertTrue(shown.first().halfWidth > e.at(actions.first()).halfWidth)
        }
        assertEquals(Presets.STANDARD, e.profile)
        assertFalse(e.canUndo)
    }

    @Test fun `everything can have turbo except its own button, and what's mostly held starts without`() {
        val e = editor(Presets.STANDARD.let { it.copy(items = it.items + Presets.usual(Action.Turbo) + Action.ARROWS.map(Presets::usual)) })
        for ((i, item) in e.profile.items.withIndex()) {
            val isOften = item.action in Action.OFTEN
            assertEquals("${item.action}", if (isOften || item.action == Action.Turbo) null else Turbo.OFF, item.turbo)
            assertEquals("${item.action}", if (isOften) Turbo.USUAL_RATE else null, e.controls[i].turbo)
        }
        e.only(Action.Turbo)
        assertFalse(e.hasTurbo)
        e.only(Action.Stick(left = true))
        assertTrue(e.hasTurbo)
        e.turbo(12)
        assertEquals(12, e.at(Action.Stick(left = true)).turbo)
        e.add(listOf(Action.DirectionPad))
        assertEquals("added later too", setOf<Int?>(Turbo.OFF), e.turbo)
    }

    @Test fun `switching turbo on takes the default, or the usual speed if that's off`() {
        val e = editor()
        e.only(press(Button.A))
        assertTrue("on, and waiting for a turbo button", e.isTurboOn)
        e.switchTurbo(false)
        assertFalse(e.isTurboOn)
        e.switchTurbo(true)
        assertEquals(setOf<Int?>(Turbo.USUAL_RATE), e.turbo)
        e.switchTurbo(false)
        assertEquals(setOf<Int?>(Turbo.OFF), e.turbo)
        e.add(listOf(Action.Turbo))
        e.only(press(Button.A))
        assertFalse(e.isTurboOn)
        e.switchTurbo(true)
        assertTrue(e.isTurboOn)
        assertEquals("as the layout", setOf<Int?>(null), e.turbo)
        e.layoutTurbo(Turbo.OFF)
        assertTrue("still the default, whatever that is", e.isTurboOn)
        e.turbo(8)
        e.tap(press(Button.B))
        e.selectAll()
        assertTrue("one of them", e.isTurboOn)
        e.switchTurbo(true)
        assertEquals("has its own already", 8, e.at(press(Button.A)).turbo)
        assertEquals(Turbo.USUAL_RATE, e.at(Action.DirectionPad).turbo)
    }

    @Test fun `switching vibration on takes the default, or medium if that's off`() {
        val e = editor()
        e.only(Action.Trigger(left = true))
        e.pull(Edge.TOP)
        assertTrue(e.isPressOn && e.isEndOn)
        e.switchPress(false)
        assertEquals(setOf<Strength?>(Strength.OFF), e.press)
        assertTrue("that's another switch", e.isEndOn)
        e.switchPress(true)
        assertEquals(setOf<Strength?>(null), e.press)
        e.layoutPress(Strength.OFF)
        assertTrue("still the default", e.isPressOn && e.isEndOn)
        e.switchPress(false)
        e.switchEnd(false)
        e.switchEnd(true)
        assertEquals(setOf<Strength?>(Strength.MEDIUM), e.end)
        assertFalse(e.isPressOn)
    }

    @Test fun `extra keys are added like any other button, also twice, and the same ones share their settings`() {
        val e = editor(Presets.of(Preset.EMPTY))
        e.add(listOf(Action.Extra(2)))
        assertEquals(setOf<Action>(Action.Extra(2)), e.chosen)
        assertEquals(ExtraKey.new(2), e.extra)
        e.add(listOf(Action.Extra(2)))
        e.renameExtra("  Jumping ")
        assertEquals(2, e.profile.items.count { it.action == Action.Extra(2) })
        assertEquals(ExtraKey("Jump"), e.extra)
        e.renameExtra(" ")
        assertEquals("an empty name changes nothing", "Jump", e.extra?.name)
        e.remove()
        assertEquals("the other one is still there", "Jump", e.profile.extra(2).name)
        e.selectAll()
        e.remove()
        assertTrue(e.profile.extras.isEmpty())
    }

    @Test fun `with a turbo button, buttons are as fast as the layout says, or as they say themselves`() {
        val e = editor()
        fun fast(button: Button) = e.at(press(button)).turbo
        e.only(press(Button.X))
        e.turbo(12)
        assertEquals(null to 12, fast(Button.A) to fast(Button.X))
        e.add(listOf(Action.Turbo))
        assertEquals("the layout's, and its own", Turbo.USUAL_RATE to 12, fast(Button.A) to fast(Button.X))
        assertEquals("every one that can", Turbo.USUAL_RATE, e.at(Action.Trigger(left = true)).turbo)
        assertNull(e.at(Action.DirectionPad).turbo)
        e.layoutTurbo(5)
        assertEquals(5 to 12, fast(Button.A) to fast(Button.X))
        e.only(press(Button.A))
        e.turbo(Turbo.OFF)
        assertNull(fast(Button.A))
        e.layoutTurbo(Turbo.OFF)
        assertEquals("only those with their own", null to 12, fast(Button.B) to fast(Button.X))
        e.only(Action.Turbo)
        e.remove()
        assertEquals(null to 12, fast(Button.B) to fast(Button.X))
    }

    @Test fun `snapping can be turned off for the layout`() {
        fun beside(snaps: Boolean) = editor().run {
            if (!snaps) snap(false)
            only(Action.Stick(left = false))
            val x = at(Action.Stick(left = false)).cx
            drag(phone.width / 2 - x + unit, 0f)
            (at(Action.Stick(left = false)).cx - phone.width / 2) to guideX
        }
        near(0f, beside(true).first, 0.5f)
        assertNotNull(beside(true).second)
        near(unit, beside(false).first, 0.5f)
        assertNull(beside(false).second)
    }

    @Test fun `blinking with turbo can be turned off for the layout`() {
        val e = editor()
        assertTrue(e.profile.blinks)
        e.blink(false)
        assertFalse(e.profile.blinks)
        e.undo()
        assertTrue(e.profile.blinks)
    }

    @Test fun `a saved group comes back in another layout as it was`() {
        val from = editor()
        assertNull("nothing selected", from.part)
        from.tap(press(Button.A))
        from.renameGroup("Mine")
        from.turbo(12)
        from.group()
        val part = from.part!!
        assertEquals("Mine", part.name)
        assertEquals(abxy, part.items.map { it.action }.toSet())
        val to = editor(Presets.of(Preset.RACING))
        val before = to.profile.items
        to.add(part)
        assertEquals(before, to.profile.items.take(before.size))
        assertEquals(abxy, to.chosen)
        assertEquals("Mine", to.groupName)
        assertEquals(setOf<Int?>(12), to.turbo)
        fun Editor.shape() = selected.map { controls[it] }.sortedBy { it.action.toString() }.let { all -> all.map { listOf(it.cx - all[0].cx, it.cy - all[0].cy, it.halfWidth) } }
        for ((a, b) in from.shape().flatten().zip(to.shape().flatten())) near(a, b, 0.5f)
        to.undo()
        assertEquals("one step", before, to.profile.items)
    }

    @Test fun `groups inside a saved one stay, those around it don't, and extra keys keep what the layout says`() {
        val e = editor()
        e.groupOf(press(Button.A), Action.DirectionPad)
        e.groupOf(press(Button.A), Action.Stick(left = true))
        e.tap(press(Button.A))
        val inner = e.part!!
        assertEquals(5, inner.items.size)
        assertEquals("itself and the four", 2, inner.groupNames.size)
        val m = editor(Presets.of(Preset.EMPTY))
        m.add(listOf(Action.Extra(1)))
        m.renameExtra("Old")
        m.add(listOf(Action.Extra(2)))
        m.renameExtra("Two")
        m.selectAll()
        m.group()
        val part = m.part!!
        val to = editor(Presets.of(Preset.EMPTY))
        to.add(listOf(Action.Extra(1)))
        to.renameExtra("New")
        to.add(part)
        assertEquals(listOf("New", "Two"), listOf(1, 2).map { to.profile.extra(it).name })
    }

    @Test fun `vibrating with turbo can be set for every button that can have it, also while it's off`() {
        val e = editor()
        e.only(press(Button.A))
        assertEquals("on for every button at first", true, e.feelsTurbo)
        e.feelTurbo(false)
        assertEquals(false, e.feelsTurbo)
        assertFalse(e.at(press(Button.A)).feelsTurbo)
        e.turbo(Turbo.OFF)
        assertEquals("kept for later", false, e.feelsTurbo)
        e.selectAll()
        assertEquals("not all of them", false, e.feelsTurbo)
        e.add(listOf(Action.Turbo))
        assertNull(e.feelsTurbo)
    }

    @Test fun `it tells which buttons have what, as it is and not by whose rule`() {
        val e = editor()
        e.add(listOf(Action.Turbo))
        e.none(); e.tap(press(Button.A)); e.startGroup(); e.tap(pad); e.finishGroup()
        assertEquals(mapOf(Turbo.USUAL_RATE to abxy, null to setOf(pad)), e.turboNow.mapValues { all -> all.value.map { it.action }.toSet() })
        assertEquals("off comes last", null, e.turboNow.keys.last())
        e.layoutTurbo(Turbo.OFF)
        assertEquals("default and off come to the same", setOf<Int?>(null), e.turboNow.keys)
        e.turbo(8)
        assertEquals(setOf<Int?>(8), e.turboNow.keys)
        assertEquals(setOf(Strength.MEDIUM), e.pressNow.keys)
    }

    @Test fun `it tells which buttons feel like what`() {
        val e = editor()
        e.only(press(Button.X)); e.feelPress(Strength.STRONG)
        e.only(press(Button.Y)); e.feelPress(Strength.OFF); e.feelTurbo(false)
        e.only(press(Button.B)); e.feelPress(Strength.MEDIUM)
        e.none(); e.tap(press(Button.A))
        assertEquals(listOf(Strength.STRONG, Strength.MEDIUM, Strength.OFF), e.pressNow.keys.toList())
        assertEquals("the same strength, by the layout or its own", setOf(press(Button.A), press(Button.B)), e.pressNow.getValue(Strength.MEDIUM).map { it.action }.toSet())
        assertEquals(mapOf(true to 3, false to 1), e.feelsTurboNow.mapValues { it.value.size })
        assertTrue("no trigger", e.endNow.isEmpty())
    }

    @Test fun `buttons with the same name are counted from the left, and the preview has the same numbers`() {
        val a = press(Button.A)
        val places = listOf(60f, 20f, 40f).map { Place(Anchor.LEFT, it, 50f, 5f, 5f, true) }
        val e = editor(Presets.of(Preset.EMPTY).copy(items = places.map { Item(a, it) } + Item(pad, Place(Anchor.RIGHT, 30f, 50f, 15f, 15f, true))))
        e.only(a)
        assertEquals("one alone needs none", listOf(null), e.numbers)
        e.turbo(8)
        e.selectAll()
        assertEquals(listOf(3, 1, 2, null), e.numbers)
        assertEquals(listOf(Member(a, 3)), e.turboNow.getValue(8))
        assertEquals(listOf(Member(a, 1), Member(a, 2), Member(pad, null)), e.turboNow.getValue(null))
        assertEquals("one for each in the preview", e.preview.items.size, e.numbers.size)
    }

    @Test fun `only linear triggers have an end to feel, and in a group it follows the rest`() {
        val e = editor()
        val (left, right) = listOf(true, false).map { Action.Trigger(left = it) }
        for (trigger in listOf(left, right)) { e.only(trigger); e.pull(Edge.TOP) }
        e.feelEnd(Strength.STRONG)
        e.none(); e.tap(right)
        assertFalse("RB has none", e.hasEnd)
        assertTrue(e.endNow.isEmpty())
        e.feelPress(Strength.LIGHT)
        assertEquals(Strength.LIGHT to Strength.LIGHT, e.at(right).let { it.press to it.end })
        e.switchPress(false)
        assertEquals("really off", Strength.OFF to Strength.OFF, e.at(right).let { it.press to it.end })
        e.only(right)
        assertTrue(e.hasEnd)
        e.feelPress(Strength.STRONG)
        assertEquals("on its own, each is set alone", Strength.STRONG to Strength.OFF, e.at(right).let { it.press to it.end })
    }

    @Test fun `a button's own turbo doesn't need the turbo button, unless the user wants that`() {
        val e = editor()
        e.add(listOf(Action.Turbo))
        e.only(press(Button.A))
        assertFalse("the default does", e.at(press(Button.A)).alwaysTurbo)
        assertTrue("so there's nothing to choose", e.alwaysTurboNow.isEmpty())
        e.turbo(5)
        assertTrue(e.at(press(Button.A)).alwaysTurbo)
        assertEquals(setOf(true), e.alwaysTurboNow.keys)
        e.alwaysTurbo(false)
        assertFalse(e.at(press(Button.A)).alwaysTurbo)
        assertEquals(setOf(false), e.alwaysTurboNow.keys)
    }

    @Test fun `some off and some at a default that's off is off for all`() {
        val e = editor()
        e.tap(press(Button.A)); e.startGroup(); e.tap(pad); e.finishGroup()
        assertFalse(e.isTurboOn)
        e.switchTurbo(true)
        assertEquals(setOf<Int?>(Turbo.USUAL_RATE), e.turbo)
    }

    @Test fun `what starts a macro belongs to the layout, and can be undone`() {
        val e = editor()
        e.add(listOf(Action.Extra(1)))
        val key = setOf<Action>(Action.Extra(1))
        assertEquals(key, e.extraStart)
        e.start(Start(key, "m1", Run.ONCE))
        e.start(Start(key, "m2", Run.WHILE_HELD))
        assertEquals("one macro for each", listOf(Start(key, "m2", Run.WHILE_HELD)), e.profile.starts)
        val both = setOf<Action>(press(Button.A), press(Button.B))
        e.start(Start(both, "m1", Run.ONCE))
        e.start(Start(both + press(Button.X), "m1", Run.ONCE), before = both)
        assertEquals(listOf(key, both + press(Button.X)), e.profile.starts.map { it.by })
        e.startNot(both + press(Button.X))
        assertEquals(1, e.profile.starts.size)
        e.undo()
        assertEquals(2, e.profile.starts.size)
        e.only(Action.Extra(1))
        e.remove()
        assertEquals("gone with its key", listOf(both + press(Button.X)), e.profile.starts.map { it.by })
    }

    @Test fun `a saved group takes the macros of its keys along, but not over what's there`() {
        val key = setOf<Action>(Action.Extra(1))
        val from = editor()
        from.add(listOf(Action.Extra(1)))
        from.start(Start(key, "m1", Run.ONCE))
        from.startGroup(); from.tap(pad); from.finishGroup()
        val part = from.part!!
        assertEquals(listOf(Start(key, "m1", Run.ONCE)), part.starts)
        val to = editor()
        to.add(part)
        assertEquals(part.starts, to.profile.starts)
        to.start(Start(key, "m2", Run.ONCE))
        to.add(part)
        assertEquals("m2", to.profile.starts.single().macro)
    }
}
