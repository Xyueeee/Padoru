package com.padoru.controller

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.padoru.core.CableProtocol
import com.padoru.core.ComingBack
import com.padoru.core.Feedback
import com.padoru.core.GamepadState
import com.padoru.core.GamepadTransport
import com.padoru.core.ModeSync
import com.padoru.core.Parts
import com.padoru.core.PressTimes
import com.padoru.core.ReportPacer
import com.padoru.core.Transfer
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Sends input to Padoru.exe over the USB cable. Usually the PC switches the phone to Android's accessory mode, which needs no
 * USB debugging. If the user chose MIDI in the phone's USB settings, it goes through [MidiCable] instead. See [CableProtocol]
 * for what they say.
 */
class UsbGamepad(context: Context, private val modes: ModeSync, private val phoneId: String) : GamepadTransport {

    /** The PC's name while Padoru.exe is on the other end, or null. Set and read on the main thread. */
    var pcName: String? = null
        private set

    /** The same PC, by the id it also has on the network. */
    var pcId: String? = null
        private set

    /** How the cable is used, for the user. Only means something while there's a [pcName]. */
    var isMidi = false
        private set

    /** Whether nothing covers the app, such as Android's own question about the cable. Set on the main thread. */
    var isInFront = false

    /** Called on the main thread when [pcName] changes. */
    var onChange: (() -> Unit)? = null

    /** Called on the main thread once the PC let go of the cable, and the user has to choose what it's for next. */
    var onNext: ((CableProtocol.Next) -> Unit)? = null

    /** Called on the main thread when the PC is about to let go of the cable, for another way to use it. */
    var onLeaving: (() -> Unit)? = null

    /** Called on the main thread if the PC has no place for this phone, while it was sending input. Says whether all are taken. */
    var onReplaced: ((ModeSync.Leave) -> Unit)? = null

    /** Called on the main thread whenever the PC says that it uses this phone. After [onReplaced], it changed its mind. */
    var onTakenBack: (() -> Unit)? = null

    /** Called on the main thread when the PC says something new about this phone's virtual controller. */
    var onFeedback: ((Feedback) -> Unit)? = null

    private val appContext = context.applicationContext
    private val usb = appContext.getSystemService(UsbManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Handler(HandlerThread("padoru-usb").apply { start() }.looper)

    /** Sending blocks for as long as nobody on the PC reads, so it can't hold up anything else. */
    private val sender = Handler(HandlerThread("padoru-usb-send").apply { start() }.looper)
    private val unsent = AtomicInteger()

    // Only touched on the main thread.
    private var isAsked = false
    private var isShown = false
    private var isWatching = false
    private var next: CableProtocol.Next? = null
    private var nextMs = 0L

    // Only touched on the worker thread.
    private var toPc: ((ByteArray) -> Unit)? = null
    private var isOverMidi = false
    private var channels = listOf<FileChannel>()
    private var isListening = false
    private var name: String? = null
    private var id: String? = null
    private var heardMs = 0L
    private var isStarted = false
    private var isInUse = false
    private var inCharge: String? = null
    private var latest = GamepadState()
    private val presses = PressTimes()
    private var pacer = newPacer()

    private val midi = MidiCable(
        appContext, worker,
        onMessage = { message -> worker.post { if (isOverMidi) understand(message, message.size) } },
        onOpen = { write ->
            if (toPc == null) {
                toPc = write
                isOverMidi = true
            }
        },
        onGone = {
            if (isOverMidi) {
                toPc = null
                isOverMidi = false
                report(null)
            }
        },
    )

    /** Whether the phone is in accessory mode now. Some phones keep listing the accessory after leaving it. */
    private var isAccessory = false
    private var accessoryMs = 0L
    private var changedMs: Long? = null

    /** Since when it's plugged into a computer, or null if it isn't. Only for the main thread. */
    var pluggedMs: Long? = null
        private set

    /** Null until Android said it, which takes a moment after [start]. Only for the main thread. */
    var isPlugged: Boolean? = null
        private set

    /** Whether accessory mode just started or ended. Only for the main thread. */
    val isNew get() = changedMs.let { it != null && now() - it < NEW_MS }

    private val changed = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == USB_STATE) {
                pluggedMs = if (intent.getBooleanExtra("connected", false)) pluggedMs ?: now() else null
                isPlugged = pluggedMs != null
                val wasAccessory = isAccessory
                isAccessory = intent.getBooleanExtra("accessory", false)
                if (isAccessory != wasAccessory) changedMs = now()
                if (!wasAccessory) accessoryMs = now()
                if (!isAccessory) {
                    isAsked = false
                    worker.post(::close)
                }
            }
            look()
            waitForNext()
        }
    }

    override fun start() {
        worker.post {
            isStarted = true
            midi.start()
        }
        isShown = true
        look()
        if (isWatching) return
        isWatching = true
        // Android repeats the current USB state right away to whoever starts listening.
        val filter = IntentFilter(USB_STATE).apply { addAction(PERMISSION_ANSWERED) }
        if (Build.VERSION.SDK_INT >= 33) appContext.registerReceiver(changed, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") appContext.registerReceiver(changed, filter)
    }

    /**
     * Keeps the cable open, as Android often can't open it again until it's replugged. Without input, the PC lets go of
     * the controller. Also keeps watching it, or the next connection couldn't start if it's unplugged meanwhile.
     */
    override fun stop() {
        isShown = false
        main.removeCallbacks(lookRunnable)
        worker.post {
            isStarted = false
            sender.post { worker.post { if (!isStarted) midi.stop() } } // Once the last message is out.
        }
    }

    override fun send(state: GamepadState, touchedMs: Long) {
        worker.post {
            latest = state
            presses.held(state, touchedMs)
            if (state != GamepadState()) playedMs = now()
            flush()
        }
    }

    /** Whether to send input. The PC still gets told about a new mode otherwise. */
    fun use(isWanted: Boolean) {
        worker.post {
            if (isInUse == isWanted) return@post
            isInUse = isWanted
            pacer = newPacer()
            if (!isWanted) {
                latest = GamepadState()
                if (name != null) write(CableProtocol.input(latest))
            }
            flush()
        }
    }

    /** Sets which PC may change the mode, and tells it this one's, if that's the one on the cable. */
    fun talkTo(pcId: String?) {
        worker.post {
            inCharge = pcId
            sayMode()
        }
    }

    /** Whether the cable can bring backups now. Only in accessory mode, as MIDI is too slow. */
    @Volatile
    var canCarry = false
        private set

    /** A question for the PC that's on its way. */
    private class Carried(question: ByteArray, val onSent: (Float) -> Unit) {
        val parts = Parts(question)
        val answer = CompletableFuture<ByteArray>()
        var isReady = false
        var sent = 0
        var heardMs = 0L
        var joiner: Parts.Joiner? = null
    }

    // Only touched on the worker thread.
    private var carried: Carried? = null
    private var playedMs = -CALM_MS

    /** Asks the PC and returns its answer. Waits for that, so not for the main thread. See [CableProtocol]. */
    fun carry(question: ByteArray, onSent: (Float) -> Unit): ByteArray {
        val new = Carried(question, onSent)
        worker.post {
            carried = new
            new.heardMs = now()
            write(CableProtocol.start(new.parts.start))
            carryOn()
        }
        try {
            return new.answer.get()
        } catch (e: ExecutionException) {
            throw e.cause as? IOException ?: IOException(e)
        }
    }

    private val carryRunnable = Runnable { carryOn() }

    /** One piece at a time, and none while someone plays, so that no press waits for it. */
    private fun carryOn() {
        worker.removeCallbacks(carryRunnable)
        val now = now()
        if (latest != GamepadState()) playedMs = now
        val carried = carried ?: return
        if (!canCarry) return endCarried(BackupLink.Problem.LOST)
        if (now - playedMs < CALM_MS) carried.heardMs = now
        else if (now - carried.heardMs > (if (carried.isReady) Transfer.SILENT_MS.toLong() else READY_MS)) {
            return endCarried(if (carried.isReady) BackupLink.Problem.LOST else BackupLink.Problem.NO_ANSWER)
        } else if (carried.isReady && carried.sent < carried.parts.count && unsent.get() == 0) {
            write(CableProtocol.part(carried.parts.part(carried.sent++))) // Once it's out, this gets called again.
            carried.heardMs = now
            carried.onSent(carried.sent.toFloat() / carried.parts.count)
        }
        worker.postDelayed(carryRunnable, CARRY_MS)
    }

    private fun endCarried(why: BackupLink.Problem) {
        carried?.answer?.completeExceptionally(BackupLink.Failed(why))
        carried = null
    }

    /** Returns whether this was part of a backup. */
    private fun hearCarried(message: ByteArray, size: Int): Boolean {
        val start = CableProtocol.start(message, size)
        val part = CableProtocol.part(message, size)
        val isReady = CableProtocol.isReady(message, size)
        if (start == null && part == null && !isReady) return false
        val carried = carried ?: return true
        carried.heardMs = now()
        if (isReady) carried.isReady = true
        if (start != null) carried.joiner = Parts.Joiner(start)
        val whole = part?.let { carried.joiner?.add(it) }
        if (whole != null) {
            this.carried = null
            carried.answer.complete(whole)
        } else if (carried.joiner?.isBroken == true) endCarried(BackupLink.Problem.LOST)
        else if (isReady) carryOn()
        return true
    }

    private fun sayMode() {
        if (name != null && id == inCharge && isStarted && unsent.get() == 0) write(CableProtocol.mode(modes.encode(), phoneId))
    }

    private val lookRunnable = Runnable { look() }

    /**
     * Keeps looking while plugged in, as Android announces accessory mode before it's ready. A moment later it also allows
     * the app by itself, if the user chose that before, so only ask if it didn't.
     */
    private fun look() {
        main.removeCallbacks(lookRunnable)
        if (!isAccessory || !isShown) return
        connect()
        main.postDelayed(lookRunnable, LOOK_MS)
    }

    private fun connect() {
        val accessory = usb?.accessoryList?.firstOrNull { CableProtocol.isPc(it.manufacturer, it.model) } ?: return
        if (usb.hasPermission(accessory)) {
            worker.post { open(accessory) }
        } else if (!isAsked && isInFront && now() - accessoryMs >= ASK_MS) { // Only once each time it's plugged in, so a no counts.
            isAsked = true
            val intent = Intent(PERMISSION_ANSWERED).setPackage(appContext.packageName)
            usb.requestPermission(accessory, PendingIntent.getBroadcast(appContext, 0, intent, PendingIntent.FLAG_MUTABLE))
        }
    }

    private fun open(accessory: UsbAccessory) {
        if (toPc != null) return
        val cable = try {
            usb?.openAccessory(accessory)
        } catch (e: RuntimeException) { // Unplugged meanwhile.
            Log.w(TAG, "can't open the cable", e)
            null
        } ?: return
        Log.i(TAG, "usb opened")
        val input = FileInputStream(cable.fileDescriptor).channel
        val output = FileOutputStream(cable.fileDescriptor).channel
        channels = listOf(input, output)
        toPc = FileOutputStream(cable.fileDescriptor)::write
        thread(name = "padoru-usb-receive") { receive(cable, input, output) }
    }

    private val helloRunnable = Runnable { sayHello() }

    /** Repeats itself until the PC is heard. See [CableProtocol] for why. */
    private fun sayHello() {
        worker.removeCallbacks(helloRunnable)
        if (!isListening) return
        if (name == null && isStarted && unsent.get() == 0) write(CableProtocol.mode(modes.encode(), phoneId))
        worker.postDelayed(helloRunnable, HELLO_MS)
    }

    /**
     * Unplugging doesn't always end a read or write, and until it ends, Android can't open the next connection. Closing the
     * channel interrupts it, which closing the cable wouldn't.
     */
    private fun close() {
        for (channel in channels) try {
            channel.close()
        } catch (e: IOException) {
            Log.d(TAG, "closing usb failed", e)
        }
    }

    private fun receive(cable: ParcelFileDescriptor, input: FileChannel, output: FileChannel) {
        val buffer = ByteArray(BUFFER_SIZE)
        try {
            waitForPc(output)
            while (true) {
                val size = input.read(ByteBuffer.wrap(buffer))
                if (size < 0) break
                val message = buffer.copyOf(size)
                worker.post { understand(message, size) }
                if (CableProtocol.isLeaving(message, size)) waitForPc(output)
            }
        } catch (e: IOException) {
            Log.i(TAG, "usb unplugged")
        }
        worker.post {
            worker.removeCallbacks(helloRunnable)
            toPc = null
            channels = emptyList()
            isListening = false
            report(null)
            try {
                cable.close()
            } catch (e: IOException) {
                Log.d(TAG, "closing usb failed", e)
            }
        }
    }

    /** Returns once Padoru.exe reads. Until then nothing may wait for a message. See [CableProtocol] for why. */
    private fun waitForPc(output: FileChannel) {
        worker.post { isListening = false }
        repeat(CableProtocol.PINGS) { output.write(ByteBuffer.wrap(CableProtocol.PING)) }
        worker.post {
            isListening = true
            sayHello()
        }
    }

    private fun understand(message: ByteArray, size: Int) {
        if (hearCarried(message, size)) return
        CableProtocol.question(message, size)?.let { write(CableProtocol.answer(it, presses.said())) }
        if (CableProtocol.isLeaving(message, size)) report(null)
        CableProtocol.pc(message, size)?.let { heard(it.pcId, it.name) }
        CableProtocol.mode(message, size)?.let {
            val leave = it.leave
            if (leave != null) {
                if (it.isRemoved && modes.wantsBack) sayMode()
                else if (isInUse) main.post { onReplaced?.invoke(leave) }
                return@let
            }
            if (name == null || id != inCharge) return@let
            modes.hear(it)
            sayMode()
            if (ComingBack.isTakenBack(it)) main.post { onTakenBack?.invoke() }
        }
        CableProtocol.feedback(message, size)?.let { main.post { onFeedback?.invoke(it) } }
        CableProtocol.next(message, size)?.let { wanted ->
            main.post {
                if (wanted != CableProtocol.Next.FILES) onLeaving?.invoke()
                next = wanted
                nextMs = now()
                waitForNext()
            }
        }
    }

    private val nextRunnable = Runnable {
        val wanted = next
        next = null
        if (wanted != null && isShown && pcName == null && now() - nextMs < NEXT_MS) onNext?.invoke(wanted)
    }

    /** The phone can change its USB mode more than once meanwhile, so this waits until that settles. */
    private fun waitForNext() {
        main.removeCallbacks(nextRunnable)
        if (next != null && !isAccessory) main.postDelayed(nextRunnable, SETTLE_MS)
    }

    private fun heard(pcId: String, pc: String) {
        heardMs = now()
        id = pcId
        if (name != null) return
        pacer = newPacer()
        report(pc)
        flush()
    }

    private val flushRunnable = Runnable { flush() }

    private fun flush() {
        worker.removeCallbacks(flushRunnable)
        if (name == null) return
        val now = now()
        if (now - heardMs > CableProtocol.LOST_MS) {
            report(null)
            return
        }
        val canSend = isStarted && isInUse && unsent.get() == 0 // Once the last message is out, this gets called again.
        if (canSend && pacer.delayFor(latest, now) == 0L) {
            write(CableProtocol.input(latest))
            pacer.sent(latest, now)
            presses.sent()
        }
        worker.postDelayed(flushRunnable, if (canSend) pacer.delayFor(latest, now) else REPEAT_MS)
    }

    private fun write(message: ByteArray) {
        val cable = toPc ?: return
        unsent.incrementAndGet()
        sender.post {
            try {
                cable(message)
            } catch (e: IOException) {
                Log.d(TAG, "usb send failed", e) // Unplugged, which ends the receiving thread too.
            }
            unsent.decrementAndGet()
            worker.post {
                flush()
                carryOn()
            }
        }
    }

    private fun report(pc: String?) {
        if (name == pc) return
        name = pc
        canCarry = pc != null && !isOverMidi
        Log.i(TAG, (if (isOverMidi) "midi " else "usb ") + if (pc == null) "lost" else "connected")
        val isMidi = isOverMidi
        val pcId = if (pc == null) null else id
        main.post {
            pcName = pc
            this.pcId = pcId
            this.isMidi = isMidi
            onChange?.invoke()
        }
    }

    private fun now() = SystemClock.uptimeMillis()

    private fun newPacer() = ReportPacer(intervalMs = 2, repeatMs = REPEAT_MS)

    private companion object {
        const val TAG = "Padoru"

        /** Sent by Android whenever something about USB changes. Its name isn't in the public API, but has never changed. */
        const val USB_STATE = "android.hardware.usb.action.USB_STATE"
        const val PERMISSION_ANSWERED = "com.padoru.controller.USB_PERMISSION"
        const val REPEAT_MS = 100L
        const val LOOK_MS = 500L
        const val ASK_MS = 1_500L
        const val HELLO_MS = 2_000L
        const val READY_MS = 3_000L
        const val CARRY_MS = 50L

        /** After the last press, before a backup goes on. */
        const val CALM_MS = 1_000L
        const val NEW_MS = 3_000L
        const val SETTLE_MS = 2_000L
        const val NEXT_MS = 60_000L

        /** Android's accessory driver wants at least this much, or it drops what doesn't fit. */
        const val BUFFER_SIZE = 16_384
    }
}
