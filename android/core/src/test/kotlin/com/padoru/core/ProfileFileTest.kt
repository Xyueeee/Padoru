package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileFileTest {
    private val text = ProfileFile.write(Presets.STANDARD)

    /** Changes the text in one place, and makes sure that it's there. */
    private fun changed(old: String, new: String): String {
        assertTrue("$old isn't in $text", old in text)
        return text.replaceFirst(old, new)
    }

    @Test fun `reading gives what was written`() {
        assertTrue(Presets.STANDARD.items.isNotEmpty())
        assertEquals(Presets.STANDARD, ProfileFile.read(text))
        val own = Profile("0123456789abcdef", "Rennen \"2\" \\ 日本 🎮\n", Preset.FIGHTING, listOf(
            Item(Action.Trigger(left = false), Place(Anchor.CENTER, -12.34f, 0.1f, 7.77f, 3.3f, false), groups = listOf(7, 2)),
            Item(Action.Trigger(left = false), Place(Anchor.LEFT, 1f, 2f, 3f)),
        ))
        assertEquals(own, ProfileFile.read(ProfileFile.write(own)))
    }

    @Test fun `where the lights are is saved, and isn't needed`() {
        for (lights in listOf(null, Spot(Anchor.RIGHT, -3.5f, 88f))) for (style in LightsStyle.entries) {
            val own = Presets.STANDARD.copy(lights = lights, lightsStyle = style)
            assertEquals(own, ProfileFile.read(ProfileFile.write(own)))
        }
        assertEquals("as v1.4 saved it", Presets.STANDARD, ProfileFile.read(org.json.JSONObject(text).apply { remove("lights"); remove("lightsStyle") }.toString()))
        assertNull(ProfileFile.read(changed("\"items\"", "\"lights\":{\"anchor\":\"LEFT\",\"x\":1e9,\"y\":1},\"items\"")))
        for ((name, style) in listOf("ICONS" to LightsStyle.ICONS, "USED" to LightsStyle.USED, "DOTS" to LightsStyle.DOTS, "UPRIGHT" to LightsStyle.UPRIGHT)) assertEquals("never changes", name, style.name)
    }

    @Test fun `how a stick or the D-pad is used is saved`() {
        for (steering in listOf(null, Steering.STICK, Steering.CROSS)) {
            val own = Presets.STANDARD.copy(items = Presets.STANDARD.items.map { if (it.action == Action.DirectionPad) it.copy(steering = steering) else it })
            assertEquals(own, ProfileFile.read(ProfileFile.write(own)))
        }
        assertEquals("never changes", listOf("STICK", "CROSS"), Steering.entries.map { it.name })
        assertNull(ProfileFile.read(changed("\"groups\"", "\"steering\":\"OTHER\",\"groups\"")))
    }

    @Test fun `every control can be saved`() {
        val all = Button.entries.map { Action.Press(it) } + Action.DirectionPad + listOf(true, false).flatMap { listOf(Action.Stick(it), Action.Trigger(it)) }
        val profile = Presets.STANDARD.copy(items = all.map { Item(it, Place(Anchor.LEFT, 1f, 2f, 3f)) })
        assertEquals(all, ProfileFile.read(ProfileFile.write(profile))?.items?.map { it.action })
    }

    @Test fun `what it doesn't know is ignored`() {
        assertEquals(Presets.STANDARD, ProfileFile.read(changed("\"id\"", "\"later\":{\"a\":[1]},\"id\"")))
        assertEquals(Presets.STANDARD, ProfileFile.read(changed("\"x\"", "\"later\":true,\"x\"")))
    }

    @Test fun `a file without the parts that have a default still opens`() {
        val old = """{"version":1,"id":"a","name":"A","preset":"STANDARD","items":[{"action":"A","anchor":"LEFT","x":1,"y":2,"halfWidth":3,"halfHeight":4,"round":true}]}"""
        assertEquals(listOf(Item(Action.Press(Button.A), Place(Anchor.LEFT, 1f, 2f, 3f, 4f, true), groups = listOf(1))), ProfileFile.read(old)?.items)
    }

    /** Everyone's saved profiles look like this, so if this fails, change the code and not the text. */
    @Test fun `the names in files never change`() {
        val names = listOf("LT", "RT", "LEFT_STICK", "RIGHT_STICK", "DPAD", "A", "B", "X", "Y", "LB", "RB", "BACK", "START", "LS", "RS", "GUIDE")
        val items = names.joinToString(",") { """{"action":"$it","anchor":"LEFT","x":1,"y":2,"halfWidth":3,"halfHeight":4,"round":true,"groups":[3]}""" }
        val old = """{"version":1,"id":"a","name":"A","preset":"STANDARD","items":[$items]}"""
        val left = listOf(Action.Trigger(left = true), Action.Trigger(left = false), Action.Stick(left = true), Action.Stick(left = false), Action.DirectionPad)
        val buttons = listOf(Button.A, Button.B, Button.X, Button.Y, Button.LB, Button.RB, Button.BACK, Button.START, Button.LS, Button.RS, Button.GUIDE)
        assertEquals((left + buttons.map { Action.Press(it) }).map { Item(it, Place(Anchor.LEFT, 1f, 2f, 3f, 4f), groups = listOf(3)) }, ProfileFile.read(old)?.items)
        assertEquals("every control is in this test", names.size, Button.entries.size + 5)
        for ((name, anchor) in listOf("LEFT" to Anchor.LEFT, "CENTER" to Anchor.CENTER, "RIGHT" to Anchor.RIGHT)) assertEquals(anchor, ProfileFile.read(old.replace("LEFT\",\"x", "$name\",\"x"))?.items?.first()?.place?.anchor)
        for ((name, preset) in listOf("STANDARD" to Preset.STANDARD, "CONTROLLER" to Preset.CONTROLLER, "FIGHTING" to Preset.FIGHTING, "TABLET" to Preset.TABLET)) assertEquals(preset, ProfileFile.read(old.replace("STANDARD", name))?.preset)
    }

    @Test fun `names of groups are kept, and layouts from before they had any get them`() {
        val own = Presets.STANDARD.let { it.copy(groupNames = it.groupNames + (1 to "Jump \"n\" run")) }
        assertEquals(own, ProfileFile.read(ProfileFile.write(own)))
        val old = org.json.JSONObject(ProfileFile.write(own)).apply { remove("groupNames") }.toString()
        assertEquals(Presets.STANDARD, ProfileFile.read(old))
        assertNull(ProfileFile.read(ProfileFile.write(own).replace("\"1\":", "\"one\":")))
        for (preset in Preset.entries) assertEquals("$preset", Presets.of(preset), ProfileFile.read(ProfileFile.write(Presets.of(preset))))
    }

    @Test fun `a control can be there twice, but there's an end to it`() {
        assertEquals(2, ProfileFile.read(changed("\"action\":\"LB\"", "\"action\":\"RB\""))?.items?.count { it.action == Action.Press(Button.RB) })
        fun many(count: Int) = ProfileFile.read(ProfileFile.write(Presets.STANDARD.copy(items = List(count) { Presets.STANDARD.items[0] })))
        assertEquals(Editor.MOST, many(Editor.MOST)?.items?.size)
        assertNull(many(Editor.MOST + 1))
        assertNull(ProfileFile.read(changed("\"groups\":[2]", "\"groups\":[-2]")))
    }

    @Test fun `anything else isn't a profile`() {
        assertNotNull(ProfileFile.read(text))
        val bad = mapOf(
            "empty" to "", "no JSON" to "hello", "a list" to "[]", "nothing in it" to "{}", "cut off" to text.dropLast(20),
            "newer" to changed("\"version\":1", "\"version\":3"), "version 0" to changed("\"version\":1", "\"version\":0"),
            "no version" to changed("\"version\"", "\"v\""),
            "unknown preset" to changed("\"STANDARD\"", "\"OTHER\""), "unknown anchor" to changed("\"LEFT\"", "\"TOP\""),
            "unknown control" to changed("\"action\":\"LB\"", "\"action\":\"Z\""),
            "x is a word" to changed("\"x\":17", "\"x\":\"far\""), "x is missing" to changed("\"x\"", "\"xx\""),
            "no width" to changed("\"halfWidth\":13", "\"halfWidth\":0"), "negative width" to changed("\"halfWidth\":13", "\"halfWidth\":-3"),
            "huge" to changed("\"halfWidth\":13", "\"halfWidth\":1e30"), "far away" to changed("\"x\":17", "\"x\":1e39"),
        )
        for ((name, wrong) in bad) assertNull(name, ProfileFile.read(wrong))
    }

    @Test fun `an id can't lead to another folder`() {
        for (id in listOf("", "..", "../x", "a/b", "a\\\\b", "A", "a.b", "a b", "a".repeat(33))) assertNull(id, ProfileFile.read(changed("\"standard\"", "\"$id\"")))
        assertNotNull(ProfileFile.read(changed("\"standard\"", "\"0123456789abcdef\"")))
    }

    @Test fun `which edge of a trigger is 1 is saved`() {
        for (full in listOf(null) + Edge.entries) {
            val own = Presets.STANDARD.copy(items = Presets.STANDARD.items.map { if (it.action == Action.Trigger(left = false)) it.copy(full = full) else it })
            assertEquals(own, ProfileFile.read(ProfileFile.write(own)))
        }
        assertEquals("never changes", listOf("TOP", "BOTTOM", "LEFT", "RIGHT"), Edge.entries.map { it.name })
        assertNull(ProfileFile.read(changed("\"groups\"", "\"full\":\"OTHER\",\"groups\"")))
    }

    @Test fun `vibration is saved, and older files have the default everywhere`() {
        val own = Presets.STANDARD.copy(
            items = Presets.STANDARD.items.mapIndexed { i, it -> it.copy(press = Strength.entries.getOrNull(i % 5), end = Strength.entries.getOrNull((i + 1) % 5)) },
            rumble = Rumble(RumbleStyle.PULSES, Strength.STRONG),
            press = Strength.LIGHT,
        )
        assertEquals(own, ProfileFile.read(ProfileFile.write(own)))
        for (style in RumbleStyle.entries) assertEquals(style, ProfileFile.read(ProfileFile.write(own.copy(rumble = Rumble(style))))!!.rumble.style)
        val text = ProfileFile.write(own)
        val older = Regex(",?\"(press|end|rumble|rumbleStrength)\":\"[A-Z]+\"").replace(text, "").replace("{,", "{")
        val read = ProfileFile.read(older)!!
        assertEquals(Rumble(RumbleStyle.FOLLOW, Strength.MEDIUM), read.rumble)
        assertTrue(read.press == Strength.MEDIUM && read.items.all { it.press == null && it.end == null })
        assertEquals("never changes", listOf("OFF", "LIGHT", "MEDIUM", "STRONG"), Strength.entries.map { it.name })
        assertEquals("never changes", listOf("OFF", "FOLLOW", "PULSES", "BUMPS"), RumbleStyle.entries.map { it.name })
        assertNull(ProfileFile.read(text.replace("PULSES", "OTHER")))
        assertNull("how strong, and off is a style", ProfileFile.read(text.replace("\"rumbleStrength\":\"STRONG\"", "\"rumbleStrength\":\"OFF\"")))
    }

    @Test fun `turbo, direction buttons and extra keys stay as they are`() {
        val place = Place(Anchor.LEFT, 20f, 20f, 7f)
        val profile = Presets.of(Preset.EMPTY).copy(
            items = listOf(Item(Action.Press(Button.A), place, turbo = 12, alwaysTurbo = false), Item(Action.Press(Button.B), place, turbo = Turbo.OFF, feelsTurbo = false), Item(Action.Arrow(Dpad.LEFT), place), Item(Action.Extra(1), place), Item(Action.Extra(3), place), Item(Action.Turbo, place)),
            extras = mapOf(
                1 to ExtraKey("Jump"),
                3 to ExtraKey.new(3),
            ),
            starts = listOf(Start(setOf(Action.Extra(1)), "m1", Run.WHILE_HELD), Start(setOf(Action.Press(Button.B), Action.Trigger(left = true), Action.Arrow(Dpad.UP)), "m2", Run.ONCE)),
            turbo = 15,
            snaps = false,
            blinks = false,
        )
        val text = ProfileFile.write(profile)
        assertEquals(profile, ProfileFile.read(text))
        assertNull("too fast", ProfileFile.read(text.replace("\"turbo\":12", "\"turbo\":16")))
        assertNull("too slow", ProfileFile.read(text.replace("\"turbo\":15", "\"turbo\":4")))
        assertNull("no stick", ProfileFile.read(text.replace("\"UP\"", "\"LEFT_STICK\"")))
        assertNull("not itself", ProfileFile.read(text.replace("\"UP\"", "\"EXTRA_1\"")))
        assertEquals("one without a name has its usual one", ExtraKey.new(1), ProfileFile.read(text.replace("\"1\":", "\"2\":"))?.extras?.get(1))
        assertEquals("never changes", listOf("ONCE", "WHILE_HELD", "UNTIL_PRESSED_AGAIN"), Run.entries.map { it.name })
        assertEquals("nothing starts with a key that isn't there", 1, ProfileFile.read(text.replace("[\"EXTRA_1\"]", "[\"EXTRA_2\"]"))?.starts?.size)
    }

    @Test fun `everything about the style comes back`() {
        fun picture(id: String) = Picture(id, Fit.FIT, 1.5f, 0.5f, -0.25f, Look.BLACK)
        val look = Look(
            Design.SOLID, Letters.OWN, Look.PICTURE, 0xFF112233.toInt(), Look.NINTENDO, mapOf(Tone.PICTURE to 40, Tone.XBOX to 70), mapOf(Tone.OTHER to 50), mapOf(Tone.NINTENDO to 60),
            "GO", picture("a1"), pressed = Look.XBOX, base = Look.PICTURE, basePicture = picture("b2"), baseSeen = mapOf(Tone.PICTURE to 30), font = Font("Dancing Script"), letterSize = 120,
        )
        val items = Presets.STANDARD.items.map { it.copy(look = look, place = it.place.copy(corners = Corners.TOP, halfHeight = 9f)) }
        val profile = Presets.STANDARD.copy(
            items = items, look = look.copy(font = Font("Mine", "d4"), base = Look.WHITE, pressed = Look.NONE, ground = Look.PICTURE, groundPicture = picture("c3"), groundSeen = mapOf(Tone.PICTURE to 20)), lightsStyle = LightsStyle.DOT, showsPlayer = false,
            starts = listOf(Start(setOf(Action.Press(Button.A), Action.Press(Button.B)), "m1", Run.WHILE_HELD, isOn = false, isTogether = true)),
        )
        assertEquals(profile, ProfileFile.read(ProfileFile.write(profile)))
        assertEquals(setOf("a1", "b2", "c3"), profile.pictures)
        assertEquals(setOf("d4"), profile.fonts)
    }

    @Test fun `a D-pad with the default turbo is told from an older file without any`() {
        val place = Place(Anchor.LEFT, 20f, 20f, 7f)
        val own = Presets.of(Preset.EMPTY).copy(items = listOf(Item(Action.DirectionPad, place, turbo = null), Item(Action.DirectionPad, place), Item(Action.Stick(left = true), place, turbo = 8), Item(Action.Press(Button.A), place, turbo = Turbo.OFF)))
        val text = ProfileFile.write(own)
        assertEquals(own, ProfileFile.read(text))
        val older = org.json.JSONObject(text).apply { getJSONArray("items").getJSONObject(0).remove("turbo") }.toString()
        assertEquals(Turbo.OFF, ProfileFile.read(older)!!.items[0].turbo)
        assertTrue("without a word about it, it's felt", ProfileFile.read(text)!!.items.all { it.feelsTurbo })
    }
}
