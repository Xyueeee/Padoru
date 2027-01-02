package com.padoru.controller

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.padoru.core.Backup
import com.padoru.core.LayoutFile
import com.padoru.core.Macro
import com.padoru.core.Profile
import com.padoru.core.Transfer
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors

/**
 * Keeps layouts on the PC and gets them back, over Wi-Fi, USB Tethering or WinUSB. One thing at a time, next to whatever is played
 * over. Only for the main thread, which also gets the results. Belongs to the whole app, as a screen can end meanwhile.
 */
class BackupLink(context: Context, private val wifi: WifiGamepad, private val usb: UsbGamepad) {
    enum class Problem { NO_LINK, NO_ANSWER, LOST, NOT_SAVED, NOT_THERE, TOO_LARGE }

    class Failed(val problem: Problem) : IOException(problem.name)

    /** What became of a layout's last backup. [problem] is null if it worked. */
    data class News(val layout: String, val problem: Problem?)

    enum class State { NONE, SAME, CHANGED }

    private val prefs = context.applicationContext.getSharedPreferences("backups", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    /** Called when anything here changed. */
    var onChange: (() -> Unit)? = null

    /** Whether there's a connection that can do it. */
    val isThere get() = wifi.isLinked || usb.canCarry

    /** Whether the user knows who else can open them. */
    var isAgreed: Boolean
        get() = prefs.getBoolean(AGREED, false)
        set(value) = prefs.edit().putBoolean(AGREED, value).apply()

    /** The layout that's being backed up, or null. */
    var saving: String? = null
        private set

    /** How much of it is there, in percent. */
    var percent = 0
        private set

    var news: News? = null

    /** All that's on the PC, or null until it said so. */
    var entries: List<Backup.Entry>? = null
        private set

    /** Why there are none. */
    var problem: Problem? = null
        private set

    /** Whether the PC is being asked for them. */
    var isLooking = false
        private set

    /** Whether the PC has this layout, as far as it last said. Compares it with [print], from [Backup.printOf]. */
    fun stateOf(layout: String, print: String) = when (prefs.getString(PRINT + layout, null)) {
        null -> State.NONE
        print -> State.SAME
        else -> State.CHANGED
    }

    fun timeOf(layout: String) = prefs.getLong(TIME + layout, 0)

    /**
     * @param previews What it looks like, see [LayoutFile.write].
     * @param pictureOf Gets the file of a picture, or null if it's gone. The same for [fontOf].
     */
    fun save(layout: Profile, macros: Map<String, Macro>, previews: Map<String, ByteArray>, fontOf: (String) -> ByteArray?, pictureOf: (String) -> ByteArray?) {
        if (saving != null) return
        saving = layout.id
        percent = 0
        news = null
        onChange?.invoke()
        work({
            val print = Backup.printOf(layout, macros)
            val question = Backup.save(wifi.phoneId, layout, print, LayoutFile.bytesOf(LayoutFile.write(layout, macros, previews, fontOf, pictureOf)))
            check(ask(question, onSent = ::sent))
            print
        }) { print, problem ->
            saving = null
            news = News(layout.id, problem)
            if (print != null) prefs.edit().putString(PRINT + layout.id, print).putLong(TIME + layout.id, System.currentTimeMillis()).apply()
        }
    }

    private fun sent(part: Float) {
        val now = (part * 100).toInt()
        main.post {
            if (now == percent) return@post
            percent = now
            onChange?.invoke()
        }
    }

    /** Asks the PC what it has. */
    fun look() {
        if (isLooking) return
        isLooking = true
        problem = null
        onChange?.invoke()
        work({ Backup.entriesIn(check(ask(Backup.list(wifi.phoneId)))) ?: throw Failed(Problem.LOST) }) { found, problem ->
            isLooking = false
            entries = found
            this.problem = problem
            if (found != null) remember(found.filter { it.phone == wifi.phoneId })
        }
    }

    private fun remember(own: List<Backup.Entry>) {
        val isAgreed = isAgreed
        prefs.edit().clear().putBoolean(AGREED, isAgreed).apply {
            for (entry in own) putString(PRINT + entry.layout, entry.print).putLong(TIME + entry.layout, entry.atMs)
        }.apply()
    }

    /** [onDone] gets what's in it, or why not. */
    fun open(entry: Backup.Entry, onDone: (LayoutFile.Result?, Problem?) -> Unit) =
        work({ LayoutFile.read(Backup.fileIn(check(ask(Backup.open(wifi.phoneId, entry.id))))) }, onDone)

    private fun <T> work(what: () -> T, then: (T?, Problem?) -> Unit) = worker.execute {
        var problem: Problem? = null
        val result = try {
            what()
        } catch (e: Failed) {
            null.also { problem = e.problem }
        } catch (_: LayoutFile.TooLarge) {
            null.also { problem = Problem.TOO_LARGE }
        } catch (e: IOException) {
            null.also { problem = Problem.LOST }.also { Log.i(TAG, "backup ended early: ${e.message}") }
        } catch (e: OutOfMemoryError) {
            null.also { problem = Problem.LOST }.also { Log.w(TAG, "backup", e) } // With many pictures on an old phone.
        }
        main.post {
            then(result, problem)
            onChange?.invoke()
        }
    }

    private fun check(answer: ByteArray): ByteArray = when (Backup.problemIn(answer)) {
        null -> answer
        Backup.Problem.NOT_THERE -> throw Failed(Problem.NOT_THERE)
        Backup.Problem.NOT_SAVED -> throw Failed(Problem.NOT_SAVED)
        Backup.Problem.UNKNOWN -> throw Failed(Problem.NO_ANSWER) // An older one, so it needs the same: an update.
    }

    /** Wi-Fi first, as it's encrypted and faster for much at once. */
    private fun ask(question: ByteArray, onSent: (Float) -> Unit = {}): ByteArray {
        val pc = wifi.peer()
        return if (pc != null) overNetwork(pc, question, onSent) else if (usb.canCarry) usb.carry(question, onSent) else throw Failed(Problem.NO_LINK)
    }

    private fun overNetwork(pc: WifiGamepad.Peer, question: ByteArray, onSent: (Float) -> Unit): ByteArray = ServerSocket(0).use { door ->
        val nonce = Transfer.nonce()
        waitFor(pc.address, door, nonce).use { line ->
            line.soTimeout = Transfer.SILENT_MS
            val from = line.getInputStream()
            val pcNonce = ByteArray(Transfer.NONCE_SIZE)
            java.io.DataInputStream(from).readFully(pcNonce)
            Transfer.write(line.getOutputStream(), Transfer.Seal(pc.key, true, nonce, pcNonce).close(question), onSent)
            Transfer.Seal(pc.key, false, nonce, pcNonce).open(Transfer.read(from)) ?: throw Failed(Problem.LOST)
        }
    }

    /** Repeats itself, as any one message can get lost. Nobody else gets in. */
    private fun waitFor(pc: InetAddress, door: ServerSocket, nonce: ByteArray): Socket {
        door.soTimeout = REPEAT_MS
        val startMs = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - startMs < ANSWER_MS) {
            wifi.meet(door.localPort, nonce)
            try {
                val line = door.accept()
                if (line.inetAddress == pc) return line
                line.close()
            } catch (_: SocketTimeoutException) {
                continue
            }
        }
        throw Failed(Problem.NO_ANSWER)
    }

    private companion object {
        const val TAG = "Padoru"
        const val AGREED = "agreed"
        const val PRINT = "print_"
        const val TIME = "time_"
        const val REPEAT_MS = 300
        const val ANSWER_MS = 5_000L
    }
}
