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
            Item(Action.Trigger(left = false), Place(Anchor.CENTER, -12.34f, 0.1f, 7.77f, 3.3f, false), isHidden = true),
        ))
        assertEquals(own, ProfileFile.read(ProfileFile.write(own)))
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
        assertEquals(listOf(Item(Action.Press(Button.A), Place(Anchor.LEFT, 1f, 2f, 3f, 4f, true))), ProfileFile.read(old)?.items)
    }

    /** Everyone's saved profiles look like this, so if this fails, change the code and not the text. */
    @Test fun `the names in files never change`() {
        val names = listOf("LT", "RT", "LEFT_STICK", "RIGHT_STICK", "DPAD", "A", "B", "X", "Y", "LB", "RB", "BACK", "START", "LS", "RS", "GUIDE")
        val items = names.joinToString(",") { """{"action":"$it","anchor":"LEFT","x":1,"y":2,"halfWidth":3,"halfHeight":4,"round":true,"hidden":true}""" }
        val old = """{"version":1,"id":"a","name":"A","preset":"STANDARD","items":[$items]}"""
        val left = listOf(Action.Trigger(left = true), Action.Trigger(left = false), Action.Stick(left = true), Action.Stick(left = false), Action.DirectionPad)
        val buttons = listOf(Button.A, Button.B, Button.X, Button.Y, Button.LB, Button.RB, Button.BACK, Button.START, Button.LS, Button.RS, Button.GUIDE)
        assertEquals((left + buttons.map { Action.Press(it) }).map { Item(it, Place(Anchor.LEFT, 1f, 2f, 3f, 4f), isHidden = true) }, ProfileFile.read(old)?.items)
        assertEquals("every control is in this test", names.size, Button.entries.size + 5)
        for ((name, anchor) in listOf("LEFT" to Anchor.LEFT, "CENTER" to Anchor.CENTER, "RIGHT" to Anchor.RIGHT)) assertEquals(anchor, ProfileFile.read(old.replace("LEFT\",\"x", "$name\",\"x"))?.items?.first()?.place?.anchor)
        for ((name, preset) in listOf("STANDARD" to Preset.STANDARD, "CONTROLLER" to Preset.CONTROLLER, "FIGHTING" to Preset.FIGHTING, "TABLET" to Preset.TABLET)) assertEquals(preset, ProfileFile.read(old.replace("STANDARD", name))?.preset)
    }

    @Test fun `each control is there only once`() {
        assertNull(ProfileFile.read(changed("\"action\":\"LB\"", "\"action\":\"RB\"")))
    }

    @Test fun `anything else isn't a profile`() {
        assertNotNull(ProfileFile.read(text))
        val bad = mapOf(
            "empty" to "", "no JSON" to "hello", "a list" to "[]", "nothing in it" to "{}", "cut off" to text.dropLast(20),
            "newer" to changed("\"version\":1", "\"version\":2"), "version 0" to changed("\"version\":1", "\"version\":0"),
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
}
