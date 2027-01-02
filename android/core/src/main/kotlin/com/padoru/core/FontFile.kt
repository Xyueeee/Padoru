package com.padoru.core

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/**
 * What letters are written in. Null in a [Look] is as the layout says, or [USUAL] for the layout itself.
 *
 * @property name What it's called. For one of the phone's that's also how it's found, so a layout can use it on any phone that has it.
 * @property file The id of a file that the user added, see [Picture.idOf], or the name of one in the app.
 */
data class Font(val name: String, val file: String? = null) {
    /** Whether every Padoru has it, so that nothing needs to be sent along. */
    val isInApp get() = this == USUAL || this == PHONE || this in BUILT_IN

    companion object {
        /** The app's own, which looks the same on every phone. */
        val USUAL = Font("", "usual")

        /** The one that's set in Android. */
        val PHONE = Font("", "phone")

        /** What else comes with the app. The names are also those of the fonts, and must stay, as layouts are saved with them. */
        val BUILT_IN = mapOf("Barlow Condensed" to "barlowcondensed", "IBM Plex Serif" to "plexserif", "Kanit" to "kanit", "Patrick Hand" to "patrickhand", "Poppins" to "poppins", "Press Start 2P" to "pressstart", "Varela Round" to "varelaround")
            .map { (name, file) -> Font(name, file) }
        const val LONGEST_NAME = 60

        /** Of a file. Enough for nearly all, except for some with all Chinese signs. */
        const val MOST_BYTES = 10 * 1024 * 1024
    }
}

/** Reads what a .ttf, .otf or .ttc file says about itself. It can come from anyone, so nothing in it is trusted. */
object FontFile {
    /** @property hasLetters Whether everything that's usually on a controller can be written with it. */
    data class About(val name: String, val weight: Int, val isItalic: Boolean, val hasLetters: Boolean)

    private const val NEEDED = "ABLRTXYZ0123456789"
    private val KINDS = setOf(0x00010000, 0x4F54544F, 0x74727565) // TrueType, "OTTO" and "true".
    private const val COLLECTION = 0x74746366 // "ttcf"
    private const val MOST_TABLES = 200
    private const val MOST_NAMES = 5000

    /** @param index Which one, for a file with several. Null if it isn't a font. */
    fun read(file: ByteBuffer, index: Int = 0): About? = try {
        file.seek(0L)
        var start = 0L
        var kind = file.getInt()
        if (kind == COLLECTION) {
            file.seek(12 + 4L * index)
            start = file.getInt().toLong() and 0xFFFFFFFFL
            file.seek(start)
            kind = file.getInt()
        }
        if (kind !in KINDS) null else about(file, tables(file, start))
    } catch (_: BufferUnderflowException) {
        null // It ends too early.
    } catch (_: IllegalArgumentException) {
        null // It points outside of itself.
    }

    private fun tables(file: ByteBuffer, start: Long): Map<String, Long> {
        file.seek(start + 4)
        val count = file.unsigned()
        if (count > MOST_TABLES) throw IllegalArgumentException("too many tables")
        file.seek(start + 12)
        return (0 until count).associate {
            val name = ByteArray(4).also(file::get).toString(Charsets.ISO_8859_1)
            file.getInt()
            val at = file.getInt().toLong() and 0xFFFFFFFFL
            file.getInt()
            name to at
        }
    }

    private fun about(file: ByteBuffer, tables: Map<String, Long>): About? {
        val name = nameIn(file, tables["name"] ?: return null) ?: return null
        val letters = tables["cmap"] ?: return null
        var weight = 400
        var isItalic = false
        tables["OS/2"]?.let {
            file.seek(it + 4)
            weight = file.unsigned()
            file.seek(it + 62)
            isItalic = file.unsigned() and 1 != 0
        }
        return About(name, weight, isItalic, hasLetters(file, letters))
    }

    /** That of the whole family, in English if there is one. */
    private fun nameIn(file: ByteBuffer, at: Long): String? {
        file.seek(at + 2)
        val count = file.unsigned()
        val texts = at + file.unsigned()
        if (count > MOST_NAMES) return null
        class Entry(val platform: Int, val language: Int, val what: Int, val length: Int, val offset: Int)
        val all = List(count) {
            val platform = file.unsigned()
            file.unsigned()
            Entry(platform, file.unsigned(), file.unsigned(), file.unsigned(), file.unsigned())
        }
        // 16 is the family, and 1 is too, unless there are more than four of it.
        val best = all.filter { it.what == 16 || it.what == 1 }.minByOrNull { entry ->
            val isEnglish = entry.platform == 3 && entry.language == 0x409 || entry.platform == 1 && entry.language == 0 || entry.platform == 0
            (if (isEnglish) 0 else 10) + (if (entry.what == 16) 0 else 5) + (if (entry.platform == 3) 0 else 1)
        } ?: return null
        file.seek(texts + best.offset)
        val text = ByteArray(best.length).also(file::get).toString(if (best.platform == 1) Charsets.ISO_8859_1 else Charsets.UTF_16BE)
        return clean(text).ifEmpty { null }
    }

    /** One line that isn't too long. */
    fun clean(name: String) = name.filter { !it.isISOControl() }.trim().take(Font.LONGEST_NAME)

    private fun hasLetters(file: ByteBuffer, at: Long): Boolean {
        file.seek(at + 2)
        val maps = List(file.unsigned().coerceAtMost(MOST_TABLES)) {
            val platform = file.unsigned()
            val encoding = file.unsigned()
            Triple(platform, encoding, at + (file.getInt().toLong() and 0xFFFFFFFFL))
        }.filter { (platform, encoding) -> platform == 0 && encoding != 5 || platform == 3 && (encoding == 1 || encoding == 10) }
        return maps.any { (_, _, map) -> NEEDED.all { hasLetter(file, map, it.code) } }
    }

    /** Only whether there's a range with it, as fonts have no ranges for what they can't write. */
    private fun hasLetter(file: ByteBuffer, map: Long, letter: Int): Boolean {
        file.seek(map)
        when (file.unsigned()) {
            4 -> {
                file.seek(map + 6)
                val parts = file.unsigned() / 2
                for (i in 0 until parts) {
                    file.seek(map + 14 + 2L * i)
                    if (file.unsigned() < letter) continue
                    file.seek(map + 16 + 2L * parts + 2L * i)
                    return file.unsigned() <= letter
                }
            }
            12 -> {
                file.seek(map + 12)
                val parts = file.getInt()
                for (i in 0 until parts) {
                    val first = file.getInt()
                    val last = file.getInt()
                    file.getInt()
                    if (letter in first..last) return true
                    if (first > letter) return false
                }
            }
        }
        return false
    }

    private fun ByteBuffer.seek(to: Long) {
        position(if (to in 0..limit()) to.toInt() else throw IllegalArgumentException("outside"))
    }

    private fun ByteBuffer.unsigned() = getShort().toInt() and 0xFFFF
}
