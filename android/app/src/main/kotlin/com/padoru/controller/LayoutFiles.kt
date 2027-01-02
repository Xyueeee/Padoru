package com.padoru.controller

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import com.padoru.core.LayoutFile
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread

/**
 * Saves and opens layouts through Android's own file window. It also lists places like Google Drive, so the app needs no
 * permission and no internet access for them.
 */
class LayoutFiles(private val activity: Activity) {
    private val main = Handler(Looper.getMainLooper())

    /** Returns false if this phone has no such window. The answer comes to [Activity.onActivityResult]. */
    fun askWhere(name: String, code: Int) = ask(Intent(Intent.ACTION_CREATE_DOCUMENT).setType(TYPE).putExtra(Intent.EXTRA_TITLE, name), code)

    /** The same. Shows all files, as Android doesn't know this kind. */
    fun askWhich(code: Int) = ask(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), code)

    /** For a picture. Most phones have a window of their own for that, which shows the newest photos first and needs no permission. */
    fun askPicture(code: Int) = try {
        activity.startActivityForResult(Intent(PICK_IMAGES).setType("image/*"), code)
        true
    } catch (_: ActivityNotFoundException) {
        ask(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*"), code)
    }

    private fun ask(question: Intent, code: Int): Boolean = try {
        activity.startActivityForResult(question.addCategory(Intent.CATEGORY_OPENABLE), code)
        true
    } catch (e: ActivityNotFoundException) {
        Log.w(TAG, "no file window", e)
        false
    }

    /** [onDone] gets what to tell the user. The place can be far away, so this may take long. */
    fun write(text: () -> String, to: Uri, onDone: (Int) -> Unit) {
        val files = activity.applicationContext.contentResolver
        inBackground(onDone) {
            var isOpen = false
            var problem = R.string.export_failed
            val worked = attempt {
                val all = try { LayoutFile.bytesOf(text()) } catch (e: LayoutFile.TooLarge) { problem = R.string.export_large; throw e }
                files.openOutputStream(to, "wt")?.use { isOpen = true; it.write(all) }
            } != null
            // Or a broken one would stay. If it couldn't even be opened, it may be an older file of the user, which is still whole.
            if (!worked && (isOpen || attempt { files.openFileDescriptor(to, "r")?.use { it.statSize } } == 0L)) attempt { DocumentsContract.deleteDocument(files, to) }
            if (worked) R.string.export_done else problem
        }
    }

    /** [onDone] gets what's in it, or null if it can't be opened. */
    fun read(from: Uri, onDone: (LayoutFile.Result?) -> Unit) {
        val files = activity.applicationContext.contentResolver
        inBackground(onDone) { attempt { files.openInputStream(from)?.use { start(it, LayoutFile.MOST_BYTES + 1) } }?.let(LayoutFile::read) }
    }

    private fun <T> inBackground(onDone: (T) -> Unit, work: () -> T) {
        thread(name = "file") {
            val result = work()
            main.post { if (!activity.isDestroyed) onDone(result) }
        }
    }

    /** What's behind the window is another app, which can fail in any way. */
    private fun <T> attempt(what: () -> T): T? = try {
        what()
    } catch (e: IOException) {
        null.also { Log.w(TAG, "file", e) }
    } catch (e: RuntimeException) {
        null.also { Log.w(TAG, "file", e) }
    } catch (e: OutOfMemoryError) {
        null.also { Log.w(TAG, "file", e) } // With many pictures on an old phone.
    }

    private companion object {
        const val TAG = "Padoru"

        /** From [android.provider.MediaStore], which only has it since Android 13. Google brought the window to older ones. */
        const val PICK_IMAGES = "android.provider.action.PICK_IMAGES"
        const val TYPE = "application/octet-stream" // Anything more exact, and Android adds an ending of its own.
    }
}

/** At most this much of it, as it can be endless. */
fun start(of: InputStream, most: Int): ByteArray {
    val all = ByteArrayOutputStream()
    val part = ByteArray(64 * 1024)
    while (all.size() < most) {
        val length = of.read(part, 0, minOf(part.size, most - all.size()))
        if (length < 0) break
        all.write(part, 0, length)
    }
    return all.toByteArray()
}
