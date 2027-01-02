package com.padoru.controller

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.padoru.core.Box
import com.padoru.core.Look
import com.padoru.core.Picture
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The pictures that layouts use, each as a file named by what's in it. They're copies, smaller and without the place and the
 * camera's data that photos have, so the user can delete the original. Nothing here waits for the disk on the screen's thread.
 */
class Pictures(private val context: Context) {
    /** One that can be drawn. */
    class Loaded(val bitmap: Bitmap) {
        private val small = IntArray(SMALL * SMALL).also { Bitmap.createScaledBitmap(bitmap, SMALL, SMALL, true).getPixels(it, 0, SMALL, 0, 0, SMALL, SMALL) }
        val width get() = bitmap.width.toFloat()
        val height get() = bitmap.height.toFloat()

        /** What's seen all over [frame] if the whole picture is at [all], with [behind] under it and around it. */
        fun colors(all: Box, frame: Box, behind: Int, opacity: Int = Look.FULL) = IntArray(EACH * EACH) { i ->
            val x = (frame.left + (i % EACH + 0.5f) / EACH * frame.width - all.left) / all.width
            val y = (frame.top + (i / EACH + 0.5f) / EACH * frame.height - all.top) / all.height
            if (x < 0 || x >= 1 || y < 0 || y >= 1) return@IntArray behind
            val color = small[(y * SMALL).toInt() * SMALL + (x * SMALL).toInt()]
            Look.mixed(color, behind, (color ushr 24) * opacity / 255)
        }

        private companion object {
            /** Enough to tell dark parts from light ones. */
            const val SMALL = 24

            /** How many places are looked at, across and down. */
            const val EACH = 12
        }
    }

    private val folder = File(context.filesDir, "pictures")
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    /** Those on the screen are held by what draws them, so none of them is loaded twice, and none stays for long after. */
    private val loaded = HashMap<String, WeakReference<Loaded>>()

    /** Being loaded, or couldn't be. */
    private val asked = HashSet<String>()
    private val listeners = LinkedHashSet<() -> Unit>()

    /** [listener] is called once another one can be drawn. */
    fun listen(listener: () -> Unit) {
        listeners += listener
    }

    /** Everything that's drawn with them is drawn again. Also for what changes as rarely, see [Fonts]. */
    fun changed() = listeners.toList().forEach { it() }

    fun forget(listener: () -> Unit) {
        listeners -= listener
    }

    /** Null while it's still loading, or if it's gone. */
    fun find(id: String?): Loaded? {
        if (id == null) return null
        loaded[id]?.get()?.let { return it }
        if (asked.add(id)) worker.execute {
            val file = fileOf(id)
            val found = if (file.exists()) attempt { Loaded(decode(ImageDecoder.createSource(file), MOST_BACKGROUND).apply { setHasMipMap(true) }) } else null
            main.post {
                if (found == null) return@post
                asked -= id
                loaded[id] = WeakReference(found)
                changed()
            }
        }
        return null
    }

    /** Calls [then] once all of [ids] can be drawn, or can't be at all. They're loaded one after the other, so the last one is enough to wait for. */
    fun whenThere(ids: Set<String>, then: () -> Unit) {
        for (id in ids) find(id)
        worker.execute { main.post(then) }
    }

    /**
     * Keeps a copy of what the user chose. [onDone] gets its id, or null if it can't be opened.
     *
     * @param isLarge Whether it's for the whole screen.
     */
    fun choose(from: Uri, isLarge: Boolean, onDone: (String?) -> Unit) = worker.execute {
        val id = attempt {
            val bitmap = decode(ImageDecoder.createSource(context.contentResolver, from), if (isLarge) MOST_BACKGROUND else MOST_BUTTON)
            QUALITIES.firstNotNullOf { quality -> pack(bitmap, quality).takeIf { it.size <= Picture.MOST_BYTES || quality == QUALITIES.last() } }.let(::keep)
        }
        main.post {
            if (id != null) asked -= id
            onDone(id)
        }
    }

    /** Those of a layout from a file. They were checked, but whether they're pictures shows when they're opened. */
    fun add(all: Map<String, ByteArray>) = worker.execute {
        for (file in all.values) attempt { keep(file) }
        main.post { asked -= all.keys }
    }

    /** What's in the file of one. Not for the screen's thread. */
    fun fileFor(id: String): ByteArray? = attempt { fileOf(id).takeIf { it.exists() }?.readBytes() }

    /** Deletes those that are in none of the files in [folders]. Only when the app starts, as the editor can still undo until then. */
    fun clean(folders: List<File>) = worker.execute {
        val all = folder.listFiles().orEmpty()
        if (all.isEmpty()) return@execute
        attempt {
            // By text, so that a layout that doesn't open right now keeps its pictures too.
            val used = folders.flatMap { it.walkTopDown().filter(File::isFile) }.map { it.readText() }
            for (file in all) if (used.none { file.nameWithoutExtension in it }) file.delete()
        }
    }

    private fun keep(file: ByteArray): String {
        val id = Picture.idOf(file)
        val to = fileOf(id)
        if (to.exists()) return id
        folder.mkdirs()
        val new = File(folder, "new.tmp")
        new.writeBytes(file)
        if (!new.renameTo(to)) throw IOException("can't rename")
        return id
    }

    /** Turned as the camera says, never larger than [most], and only the first picture if it's moving. */
    private fun decode(source: ImageDecoder.Source, most: Int) = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = most.toFloat() / max(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
    }

    private fun pack(bitmap: Bitmap, quality: Int) = ByteArrayOutputStream().also {
        @Suppress("DEPRECATION") // The replacement needs Android 11.
        bitmap.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, quality, it)
    }.toByteArray()

    private fun fileOf(id: String) = File(folder, "$id.webp")

    /** It can come from any app and be anything. */
    private fun <T> attempt(what: () -> T): T? = try {
        what()
    } catch (e: IOException) {
        null.also { Log.w(TAG, "picture", e) }
    } catch (e: RuntimeException) {
        null.also { Log.w(TAG, "picture", e) }
    } catch (e: OutOfMemoryError) {
        null.also { Log.w(TAG, "picture", e) }
    }

    private companion object {
        const val TAG = "Padoru"

        // The longer side, in pixels.
        const val MOST_BACKGROUND = 2400
        const val MOST_BUTTON = 1200
        val QUALITIES = listOf(90, 75, 50, 25)
    }
}
