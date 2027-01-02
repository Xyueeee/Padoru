package com.padoru.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FontFileTest {
    /** As small as one can be: a name, and which letters it has. */
    private fun font(name: String = "My Font", first: Int = 32, last: Int = 126, kind: Int = 0x00010000): ByteArray {
        fun part(what: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).what() }.toByteArray()
        val text = name.toByteArray(Charsets.UTF_16BE)
        val names = part {
            for (it in listOf(0, 1, 18, 3, 1, 0x409, 1, text.size, 0)) writeShort(it)
            write(text)
        }
        val letters = part {
            for (it in listOf(0, 1, 3, 1)) writeShort(it)
            writeInt(12)
            for (it in listOf(4, 32, 0, 4, 0, 0, 0, last, 0xFFFF, 0, first, 0xFFFF, 0, 0, 0, 0)) writeShort(it)
        }
        val start = 12 + 2 * 16
        return part {
            writeInt(kind)
            for (it in listOf(2, 0, 0, 0)) writeShort(it)
            for ((tag, at, size) in listOf(Triple("cmap", start, letters.size), Triple("name", start + letters.size, names.size))) {
                writeBytes(tag); writeInt(0); writeInt(at); writeInt(size)
            }
            write(letters)
            write(names)
        }
    }

    @Test fun `those in the app are whole, have all letters and come with their licence`() {
        val folder = listOf("../app", "app").map { java.io.File(it, "src/main/assets/fonts") }.first { it.exists() }
        assertEquals(Font.BUILT_IN.map { it.file }.toSet() + "barlow", folder.list()!!.filter { it.endsWith(".ttf") }.map { it.removeSuffix(".ttf") }.toSet())
        for (font in Font.BUILT_IN + Font("Barlow", "barlow")) {
            val about = read(java.io.File(folder, "${font.file}.ttf").readBytes())!!
            assertEquals(font.name, about.name.removeSuffix(" Medium"))
            assertEquals(font.name, true, about.hasLetters)
            assertEquals(true, "SIL OPEN FONT LICENSE" in java.io.File(folder, "${font.file}-OFL.txt").readText())
        }
    }

    private fun read(file: ByteArray) = FontFile.read(ByteBuffer.wrap(file))

    @Test fun `its name and whether it has the letters`() {
        assertEquals(FontFile.About("My Font", 400, isItalic = false, hasLetters = true), read(font()))
        assertEquals("only small letters", false, read(font(first = 97))!!.hasLetters)
        assertEquals("without numbers", false, read(font(first = 65))!!.hasLetters)
    }

    @Test fun `a name that would break a page is cleaned`() {
        assertEquals("AB", read(font("A\nB\u0000 "))!!.name)
        assertEquals(Font.LONGEST_NAME, read(font("x".repeat(500)))!!.name.length)
        assertNull("without any", read(font("  ")))
    }

    @Test fun `what isn't a font, or is damaged at any place`() {
        for (text in listOf("", "abc", "not a font at all")) assertNull(read(text.toByteArray()))
        assertNull(read(font(kind = 0x504B0304)))
        val whole = font()
        for (length in whole.indices) read(whole.copyOf(length))
        for (at in whole.indices) for (value in listOf(0, 0x7F, 0x80, 0xFF)) read(whole.copyOf().also { it[at] = value.toByte() })
    }
}
