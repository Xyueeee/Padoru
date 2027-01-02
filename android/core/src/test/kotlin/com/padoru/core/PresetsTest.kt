package com.padoru.core

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetsTest {
    private val phones = listOf(1280f to 720f, 1920f to 1080f, 2340f to 1080f, 2400f to 1080f, 3120f to 1440f)
    private val tablets = listOf(2560f to 1600f, 2048f to 1536f, 1600f to 1200f)
    private val sticks = listOf(Action.Stick(left = true), Action.Stick(left = false), Action.Press(Button.LS), Action.Press(Button.RS))

    /** What the controllers they're made after don't have either. */
    private val missing = mapOf(
        Preset.EMPTY to Presets.STANDARD.items.map { it.action },
        Preset.FIGHTING to sticks,
        Preset.LEVERLESS to sticks + Action.DirectionPad,
        Preset.SIX_BUTTONS to sticks,
        Preset.RETRO to sticks + Action.Trigger(left = true) + Action.Trigger(left = false) + Action.Press(Button.GUIDE),
        Preset.RACING to sticks - Action.Stick(left = true),
    )

    private fun controls(preset: Preset, w: Float, h: Float) = Presets.of(preset).layout(0f, 0f, w, h).controls
    private fun press(vararg buttons: Button) = buttons.map { Action.Press(it) }

    private fun areApart(a: Control, b: Control): Boolean {
        val dx = abs(a.cx - b.cx)
        val dy = abs(a.cy - b.cy)
        return if (a.round && b.round) hypot(dx, dy) >= a.halfWidth + b.halfWidth else dx >= a.halfWidth + b.halfWidth || dy >= a.halfHeight + b.halfHeight
    }

    @Test fun `each has every control once, and says which one it is`() {
        for (preset in Preset.entries) {
            val profile = Presets.of(preset)
            assertEquals(preset, profile.preset)
            val added = when (preset) {
                Preset.LEVERLESS -> Action.ARROWS
                Preset.RETRO -> listOf(Action.Turbo)
                else -> emptyList()
            }
            assertEquals("$preset", Presets.STANDARD.items.map { it.action }.toSet() - missing[preset].orEmpty().toSet() + added, profile.items.map { it.action }.toSet())
            assertEquals("$preset", profile.items.size, profile.items.map { it.action }.toSet().size)
        }
        assertEquals("all are different", Preset.entries.size, Preset.entries.map { Presets.of(it).items }.toSet().size)
    }

    @Test fun `nothing overlaps or leaves the screen, on phones and tablets`() {
        for (preset in Preset.entries) for ((w, h) in phones + tablets) {
            val all = controls(preset, w, h)
            for (c in all) {
                val name = "$preset: ${c.action} on $w x $h"
                assertTrue(name, c.cx - c.halfWidth >= 0 && c.cx + c.halfWidth <= w && c.cy - c.halfHeight >= 0 && c.cy + c.halfHeight <= h)
            }
            for (a in all) for (b in all) if (a !== b) assertTrue("$preset: ${a.action} and ${b.action} on $w x $h", areApart(a, b))
        }
    }

    /** 7 units from the edge, 56 x 10 for the icons, and 26 dp below for the words. The smallest phones are 360 dp high. */
    @Test fun `nothing is on the lights or their words`() {
        for (preset in Preset.entries) for ((w, h) in phones) {
            val unit = Profile.unit(w, h)
            val lights = Control(Action.DirectionPad, w / 2, 16f * unit, 28f * unit, 9f * unit, round = false)
            for (c in controls(preset, w, h)) assertTrue("$preset: ${c.action} on $w x $h", areApart(c, lights))
        }
    }

    @Test fun `fighting has two rows and a large D-pad, without sticks`() {
        val items = Presets.of(Preset.FIGHTING).items
        assertTrue(items.none { it.action in sticks })
        val (w, h) = phones.last()
        val right = controls(Preset.FIGHTING, w, h).filter { it.cx > w / 2 && it.cy > h / 3 }
        val (upper, lower) = right.sortedBy { it.cy }.chunked(4).map { row -> row.sortedBy { it.cx }.map { it.action } }
        assertEquals(press(Button.X, Button.Y, Button.RB, Button.LB), upper)
        assertEquals(press(Button.A, Button.B) + Action.Trigger(left = false) + Action.Trigger(left = true), lower)
        fun pad(preset: Preset) = Presets.of(preset).items.single { it.action == Action.DirectionPad }.place.halfWidth
        assertTrue(pad(Preset.FIGHTING) > pad(Preset.STANDARD))
        assertEquals("a joystick, as on real ones", Steering.STICK, items.single { it.action == Action.DirectionPad }.steering)
    }

    @Test fun `six buttons are two rows of three, in the same order as for fighting`() {
        fun rows(preset: Preset, first: Int) = controls(preset, 2340f, 1080f).filter { it.round && it.cx > 1170 && it.cy > 400 && it.action !in press(Button.START, Button.GUIDE) }
            .sortedBy { it.cy }.let { all -> all.chunked(all.size / 2).map { row -> row.sortedBy { it.cx }.take(first).map { it.action } } }
        assertEquals(rows(Preset.FIGHTING, 3), rows(Preset.SIX_BUTTONS, 3))
    }

    @Test fun `for racing and shooters, what's pressed most is the largest on the right`() {
        for (preset in listOf(Preset.RACING, Preset.SHOOTER)) {
            val right = Presets.of(preset).items.filter { it.place.anchor == Anchor.RIGHT && it.action !is Action.Stick }
            assertEquals(Action.Trigger(left = false), right.maxBy { it.place.halfWidth * it.place.halfHeight }.action)
        }
    }

    @Test fun `the one like a controller has triggers that are taller than wide`() {
        for (item in Presets.of(Preset.CONTROLLER).items.filter { it.action is Action.Trigger }) assertTrue(item.place.halfHeight > item.place.halfWidth)
    }

    /** Thumbs don't grow with the screen. An 11-inch tablet is about 236 mm wide. */
    @Test fun `on a tablet, everything for the thumbs is near the lower corners and as large as on a phone`() {
        val (w, h) = tablets.first()
        val mm = w / 236
        val all = controls(Preset.TABLET, w, h)
        val a = all.single { it.action == Action.Press(Button.A) }
        assertTrue("${2 * a.halfWidth / mm} mm", 2 * a.halfWidth / mm in 9f..14f)
        for (c in all.filter { it.action !in press(Button.BACK, Button.GUIDE, Button.START) }) {
            val far = hypot(minOf(c.cx, w - c.cx), h - c.cy) / mm
            assertTrue("${c.action}: $far mm", far < 95)
        }
        assertNotEquals(a.halfWidth, controls(Preset.STANDARD, w, h).single { it.action == a.action }.halfWidth)
    }

    @Test fun `racing and the one like a controller have linear triggers, and every other one tactile ones`() {
        for (preset in Preset.entries) for (item in Presets.of(preset).items) {
            val isPedal = preset in listOf(Preset.RACING, Preset.CONTROLLER) && item.action is Action.Trigger
            assertEquals("$preset: ${item.action}", if (isPedal) Edge.TOP else null, item.full)
        }
    }

    @Test fun `in every layout, what's pressed often has the default turbo, and the rest has none`() {
        for (preset in Preset.entries) for (item in Presets.of(preset).items) assertEquals("$preset ${item.action}", if (item.action in Action.OFTEN || !item.action.canRepeat) null else Turbo.OFF, item.turbo)
    }
}
