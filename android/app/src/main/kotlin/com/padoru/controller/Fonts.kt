package com.padoru.controller

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.SystemFonts
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.padoru.core.Font
import com.padoru.core.FontFile
import com.padoru.core.Picture
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * What letters can be written in: the fonts that the phone has, and those that the user added. Nothing here waits for the disk on
 * the screen's thread.
 *
 * @param onChange Called once letters may look different.
 */
class Fonts(private val context: Context, private val onChange: () -> Unit) {
    class Found(val font: Font, val face: Typeface)

    private class Source(val file: File, val index: Int)

    private val folder = File(context.filesDir, "fonts")
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var isAsked = false

    /** Null until they were looked for. */
    var ofPhone: List<Found>? = null
        private set
    var added = emptyList<Found>()
        private set

    /** Finds out which there are, the first time that any is needed. */
    fun look() {
        if (isAsked) return
        isAsked = true
        worker.execute {
            val mine = folder.listFiles().orEmpty().filter { it.extension == "ttf" }.mapNotNull { attempt { open(it) } }.sorted()
            val all = attempt(::search).orEmpty().sorted()
            main.post {
                added = mine
                ofPhone = all
                onChange()
            }
        }
    }

    /** The usual one if this phone hasn't got it, or not yet. */
    fun of(font: Font?): Typeface = if (font == Font.PHONE) phone else if (font == null || font == Font.USUAL) usual else if (font.isInApp) inApp(font.file!!) else find(font)?.face ?: usual

    /** Also while it isn't known yet. */
    fun isMissing(font: Font) = !font.isInApp && find(font) == null && ofPhone != null

    private val usual by lazy { inApp("barlow") }
    private val phone by lazy { Typeface.create(Typeface.DEFAULT, 500, false) }

    /** Those that come with the app, by their file. */
    private val inApp = HashMap<String, Typeface>()

    private fun inApp(file: String) = inApp.getOrPut(file) { attempt { Typeface.createFromAsset(context.assets, "fonts/$file.ttf") } ?: MEDIUM }

    private fun find(font: Font): Found? {
        look()
        return if (font.file != null) added.find { it.font.file == font.file } else ofPhone?.find { it.font.name == font.name }
    }

    /** Keeps a copy of what the user chose. [onDone] gets it, or what's wrong with it. */
    fun choose(from: Uri, onDone: (Font?, Int) -> Unit) {
        look()
        worker.execute {
            val file = attempt { context.contentResolver.openInputStream(from)?.use { start(it, Font.MOST_BYTES + 1) } }
            val isLarge = file != null && file.size > Font.MOST_BYTES
            val found = if (file == null || isLarge) null else attempt { keep(file) }
            main.post {
                if (found != null) put(found)
                onDone(found?.font, if (isLarge) R.string.font_large else R.string.font_failed)
            }
        }
    }

    /** Those of a layout from a file. */
    fun add(all: Map<String, ByteArray>) {
        if (all.isEmpty()) return
        look()
        worker.execute {
            val found = all.values.mapNotNull { attempt { keep(it) } }
            main.post { found.forEach(::put) }
        }
    }

    private fun put(new: Found) {
        added = (added.filter { it.font.file != new.font.file } + new).sorted()
        onChange()
    }

    fun delete(font: Font) {
        added = added.filter { it.font.file != font.file }
        worker.execute { font.file?.let { fileOf(it).delete() } }
        onChange()
    }

    /** What's in the file of one. Not for the screen's thread. */
    fun fileFor(id: String): ByteArray? = attempt { fileOf(id).takeIf { it.exists() }?.readBytes() }

    private fun fileOf(id: String) = File(folder, "$id.ttf")

    /** Null if Android can't use it. */
    private fun keep(file: ByteArray): Found? {
        val id = Picture.idOf(file)
        fileOf(id).takeIf { it.exists() }?.let { return open(it) }
        folder.mkdirs()
        val new = File(folder, "new.tmp")
        new.writeBytes(file)
        if (about(new) == null || Typeface.Builder(new).build() == null) {
            new.delete()
            return null
        }
        if (!new.renameTo(fileOf(id))) throw IOException("can't rename")
        return open(fileOf(id))
    }

    private fun about(file: File, index: Int = 0) = RandomAccessFile(file, "r").use { FontFile.read(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()), index) }

    private fun open(file: File): Found? {
        val about = about(file) ?: return null
        return Typeface.Builder(file).build()?.let { Found(Font(about.name, file.nameWithoutExtension), it) }
    }

    /** One of each family, without those that are only there for the signs of other languages. */
    private fun search(): List<Found> {
        val all = if (Build.VERSION.SDK_INT >= 29) SystemFonts.getAvailableFonts().filter { it.localeList.isEmpty }.mapNotNull { font -> font.file?.let { Source(it, font.ttcIndex) } }
        else File("/system/fonts").listFiles().orEmpty().filter { it.extension in listOf("ttf", "otf") && !it.name.startsWith("Noto") }.map { Source(it, 0) }
        return all.distinctBy { it.file to it.index }
            .mapNotNull { source -> attempt { about(source.file, source.index) }?.let { it to source } }
            .filter { (about) -> about.hasLetters && !about.isItalic && !about.name.startsWith(".") }
            .groupBy { (about) -> about.name }.values.mapNotNull { family ->
                // As strong as the app's own letters, as far as there's one.
                val (about, source) = family.minBy { (about) -> abs(about.weight - 500) }
                attempt { Typeface.Builder(source.file).setTtcIndex(source.index).build() }?.let { Found(Font(about.name), it) }
            }
    }

    private fun List<Found>.sorted() = sortedBy { it.font.name.lowercase() }

    /** It can come from any app and be anything. */
    private fun <T> attempt(what: () -> T): T? = try {
        what()
    } catch (e: IOException) {
        null.also { Log.w(TAG, "font", e) }
    } catch (e: RuntimeException) {
        null.also { Log.w(TAG, "font", e) }
    } catch (e: OutOfMemoryError) {
        null.also { Log.w(TAG, "font", e) }
    }

    private companion object {
        const val TAG = "Padoru"
    }
}
