package com.padoru.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** As in the PC app, which reads the same file. */
class HelpTest {
    @Test fun `reads groups, questions, answers and where more is`() {
        val text = "About this file.\n\n= Cable\n\n? One?\nFirst line.\nSecond line.\n@phone HELP_WINUSB\n@pc WinUsb 1\n@words usb wire\n\n? Two?\nAnswer.\n\n= Playing\n\n? Three?\nYes.\n"
        val topics = listOf(Topic("Cable", "One?", "First line.\nSecond line.", Page.HELP_WINUSB, "usb wire"), Topic("Cable", "Two?", "Answer."), Topic("Playing", "Three?", "Yes."))
        assertEquals(topics, Help.read(text))
        assertEquals("also with the line ends of Windows", topics, Help.read(text.replace("\n", "\r\n")))
    }

    @Test fun `every question has an answer, once`() {
        assertTrue(Help.all.size > 40)
        for (topic in Help.all) assertTrue(topic.question, topic.group.isNotEmpty() && topic.answer.length > 20 && "  " !in topic.answer)
        assertEquals(Help.all.size, Help.all.distinctBy { it.question }.size)
        assertEquals("each group is in one piece", Help.all.map { it.group }.distinct().size, 1 + Help.all.zipWithNext().count { (a, b) -> a.group != b.group })
    }

    /** What someone may type who doesn't know our words. */
    @Test fun `finds what people ask`() {
        fun found(text: String) = Help.all.filter { it.isFound(text) }.map { it.question }
        for (text in listOf("game wont detect", "game won't detect", "not working", "dinput", "ghost controller", "still appears", "lag", "uninstall", "virus", "ps5", "iphone", "drift"))
            assertTrue(text, found(text).isNotEmpty())
        assertTrue("The game doesn't detect my phone" in found("doesn’t detect"))
        assertTrue("Why is my phone still a controller in Windows after I closed Padoru?" in found("leftover"))
        assertEquals(emptyList<String>(), found("zebra"))
        for (topic in Help.all) assertFalse(topic.question, '@' in topic.answer)
    }

    @Test fun `its icons exist`() {
        val icons = Help.all.flatMap { topic -> Help.ICON.findAll(topic.answer).map { it.groupValues[1] } }
        assertTrue(icons.isNotEmpty())
        for (icon in icons) assertTrue(icon, File("../app/src/main/res/drawable/ic_$icon.xml").exists())
    }

    /** As it's read on the other device too. */
    @Test fun `it never says here or this phone`() {
        for (topic in Help.all) assertFalse(topic.question, Regex("\\b(here|this (phone|PC))\\b", RegexOption.IGNORE_CASE).containsMatchIn((topic.question + " " + topic.answer).replace("Remove this phone", "")))
    }
}
