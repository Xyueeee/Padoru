package com.padoru.controller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.padoru.core.GamepadState
import com.padoru.core.GamepadTransport
import com.padoru.core.HidGamepad
import com.padoru.core.Mode
import com.padoru.core.ModeSync
import com.padoru.core.ReportPacer

/**
 * Makes the phone a Bluetooth gamepad using Android's HID device profile.
 *
 * Everything runs on one background thread, so presses and releases stay in order and slow Bluetooth calls
 * never hold up touch handling.
 *
 * The caller must hold BLUETOOTH_CONNECT (Android 12+) before calling [start].
 */
@SuppressLint("MissingPermission")
class BluetoothGamepad(context: Context, private val modes: ModeSync, private val phoneId: String) : GamepadTransport {

    /** Set and called on the main thread. */
    var onStatus: ((Status) -> Unit)? = null

    /** Called on the main thread if the PC has no place for this phone, and whether that's because all are taken. */
    var onReplaced: ((ModeSync.Leave) -> Unit)? = null

    sealed interface Status {
        data object BluetoothOff : Status
        data object Unsupported : Status
        data object Blocked : Status
        data object Starting : Status
        data object Ready : Status

        /** Keeps calling this PC, but it doesn't answer. */
        data class Unreachable(val name: String?) : Status
        data class Connecting(val name: String?) : Status

        /** @property isXbox Whether Padoru.exe takes the input. Otherwise games use this gamepad directly. */
        data class Connected(val name: String?, val isXbox: Boolean) : Status
    }

    private val appContext = context.applicationContext
    private val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
    private val prefs = appContext.getSharedPreferences("bluetooth", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("padoru-bluetooth").apply { start() }
    private val worker = Handler(thread.looper)

    // Only touched on the worker thread.
    private var session: Session? = null

    /** A run that was stopped before Android finished registering it. Reused if we start again, else cleaned up. */
    private var lingering: Session? = null
    private var hid: BluetoothHidDevice? = null
    private var host: BluetoothDevice? = null
    private var latest = GamepadState()
    private var pacer = newPacer()

    /** When Padoru.exe last asked for input on its private channel, or null. See [HidGamepad]. */
    private var claimedMs: Long? = null
    private var reportId = HidGamepad.REPORT_ID

    /** False while waiting for a new PC, as calling the old one gets in the way of being found. */
    private var mayReconnect = true
    private var attempts = 0

    /** Leaves out things like earbuds. */
    val pairedComputers: List<BluetoothDevice>
        get() = adapter?.bondedDevices.orEmpty()
            .filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER }
            .sortedBy { it.name.orEmpty() }

    val isOff: Boolean
        get() = adapter?.isEnabled == false

    /** The PC to call, or null if there's none, or Bluetooth is off. */
    val lastPc: BluetoothDevice?
        get() {
            val address = prefs.getString(LAST_HOST, null) ?: return null
            return adapter?.takeIf { it.isEnabled }?.bondedDevices.orEmpty().firstOrNull { it.address == address }
        }

    /** Whether there's a PC that should answer without the user doing anything. */
    val isSetUp: Boolean
        get() = lastPc != null && !prefs.getBoolean(IS_GUESS, false)

    override fun start() {
        worker.post {
            if (session != null) return@post
            when {
                adapter == null -> report(Status.Unsupported)
                !adapter.isEnabled -> report(Status.BluetoothOff)
                lingering != null -> {
                    session = lingering
                    hid = lingering?.proxy
                    lingering = null
                    report(Status.Starting)
                }
                else -> {
                    val new = Session()
                    session = new
                    report(Status.Starting)
                    if (adapter.getProfileProxy(appContext, new, BluetoothProfile.HID_DEVICE)) new.waitForService()
                    else {
                        session = null
                        report(Status.Unsupported)
                    }
                }
            }
        }
    }

    override fun send(state: GamepadState) {
        worker.post {
            latest = state
            flush()
        }
    }

    override fun stop() {
        worker.post(::shutDown)
    }

    /**
     * Connects now, or once it's started.
     *
     * @param isGuess Whether the user never said that this PC can be used over Bluetooth.
     */
    fun pick(device: BluetoothDevice, isGuess: Boolean) {
        if (isGuess && lastPc == device) return
        prefs.edit().putString(LAST_HOST, device.address).putBoolean(IS_GUESS, isGuess).apply()
        worker.post {
            mayReconnect = true
            attempts = 0
            if (host == device) reportConnected(device)
            else if (session?.isReady == true) call(device)
        }
    }

    /** Leaves the last PC. It stays paired. */
    fun forgetPc() {
        prefs.edit().remove(LAST_HOST).apply()
        worker.post {
            worker.removeCallbacks(reconnect)
            host?.let { hid?.disconnect(it) }
            if (session?.isReady == true) report(Status.Ready)
        }
    }

    /** Leaves the last PC alone until there's a new connection. */
    fun waitForNewPc() {
        worker.post {
            mayReconnect = false
            worker.removeCallbacks(reconnect)
        }
    }

    private val reconnect = Runnable { if (host == null && session?.isReady == true) callLastPc() }

    private fun callLastPc() {
        if (mayReconnect) lastPc?.let(::call)
    }

    private fun call(device: BluetoothDevice) {
        val hid = hid ?: return
        host?.takeIf { it != device }?.let { hid.disconnect(it) }
        if (hid.connect(device)) report(Status.Connecting(device.name)) else notConnected()
    }

    /** Keeps trying, less and less often, as the PC may be asleep or out of range. */
    private fun notConnected() {
        val pc = lastPc
        report(if (mayReconnect && pc != null) Status.Unreachable(pc.name) else Status.Ready)
        worker.removeCallbacks(reconnect)
        if (mayReconnect) worker.postDelayed(reconnect, (RECONNECT_MS shl attempts).coerceAtMost(MAX_RECONNECT_MS))
        attempts = (attempts + 1).coerceAtMost(3)
    }

    private val flushRunnable = Runnable { flush() }

    private fun flush() {
        worker.removeCallbacks(flushRunnable)
        val hid = hid ?: return
        val host = host ?: return
        val now = SystemClock.uptimeMillis()
        val isClaimed = modes.mode != Mode.PLAIN && claimedMs?.let { now - it < CLAIM_MS } == true
        val wanted = if (isClaimed) HidGamepad.PC_APP_REPORT_ID else HidGamepad.REPORT_ID
        if (wanted != reportId) {
            // Lets go of everything on the channel it leaves, or what's held would stay held there.
            if (!hid.sendReport(host, reportId, encode(reportId, GamepadState()))) {
                worker.postDelayed(flushRunnable, REPORT_INTERVAL_MS)
                return
            }
            Log.i(TAG, "PC app is using us: $isClaimed")
            reportId = wanted
            pacer = newPacer()
            reportConnected(host)
        }
        var wait = pacer.delayFor(latest, now)
        if (wait == 0L) {
            if (hid.sendReport(host, reportId, encode(reportId, latest))) pacer.sent(latest, now)
            // If the radio refused it, this is still 0: try again shortly, or a lost release leaves a button stuck.
            wait = pacer.delayFor(latest, now).coerceAtLeast(REPORT_INTERVAL_MS)
        }
        worker.postDelayed(flushRunnable, wait)
    }

    private fun encode(id: Int, state: GamepadState) =
        if (id == HidGamepad.PC_APP_REPORT_ID) HidGamepad.encodeForPcApp(state, modes.mode, modes.isNew) else HidGamepad.encode(state)

    private fun reportConnected(device: BluetoothDevice) =
        report(Status.Connected(device.name, isXbox = reportId == HidGamepad.PC_APP_REPORT_ID))

    private fun shutDown() {
        val old = session ?: return
        session = null
        worker.removeCallbacks(flushRunnable)
        worker.removeCallbacks(reconnect)
        mayReconnect = true
        attempts = 0
        hid?.let { hid ->
            host?.let {
                hid.sendReport(it, reportId, encode(reportId, GamepadState()))
                hid.disconnect(it)
            }
        }
        old.stop()
        hid = null
        host = null
        latest = GamepadState()
    }

    private fun report(status: Status) {
        main.post { onStatus?.invoke(status) }
    }

    /** Bluetooth was switched off, or Android took the gamepad role away from us. */
    private fun lostService() {
        shutDown()
        report(if (adapter?.isEnabled == true) Status.Blocked else Status.BluetoothOff)
    }

    /**
     * One start-to-stop run. Android can deliver callbacks late, so each run checks it's still the current one;
     * otherwise leaving the app and coming straight back lets the old run shut down the new one.
     */
    private inner class Session : BluetoothHidDevice.Callback(), BluetoothProfile.ServiceListener {
        private val isCurrent get() = session === this
        val isReady get() = phase == Phase.REGISTERED

        var proxy: BluetoothHidDevice? = null
            private set
        private var phase = Phase.BINDING
        private var interrupted = false
        private var retried = false
        private val onTimeout = Runnable(::timedOut)

        /** Asks to become the gamepad. The answer comes in [onAppStatusChanged], often 6 to 12 seconds later. */
        private fun register() {
            phase = Phase.REGISTERING
            callRegister()
            restartTimeout()
        }

        /**
         * Clears out a half-finished registration, then registers again.
         *
         * If the app leaves the screen mid-registration, Android forgets who asked but the Bluetooth stack still
         * registers. Nothing can be sent, and new attempts are refused. Asking again makes Android remember us, which
         * lets the unregister through.
         */
        private fun reset() {
            phase = Phase.RESETTING
            callRegister()
            proxy?.unregisterApp()
            restartTimeout()
        }

        private fun callRegister() {
            // Don't trust the result: some phones return false and then register anyway.
            proxy?.registerApp(SDP, null, null, { worker.post(it) }, this)
        }

        private fun restartTimeout(ms: Long = REGISTER_TIMEOUT_MS) {
            worker.removeCallbacks(onTimeout)
            worker.postDelayed(onTimeout, ms)
        }

        /** On phones whose maker left this out, Android says yes but then never answers. */
        fun waitForService() = restartTimeout(SERVICE_TIMEOUT_MS)

        private fun timedOut() {
            if (phase == Phase.BINDING) {
                phase = Phase.DONE
                if (!isCurrent) return
                session = null
                report(Status.Unsupported)
            } else if (isCurrent && phase == Phase.REGISTERING && !retried) {
                retried = true
                reset()
            } else {
                phase = Phase.DONE
                if (isCurrent) lostService() else release()
            }
        }

        /** Called once this run is no longer the current one. */
        fun stop() {
            if (phase == Phase.REGISTERING || phase == Phase.RESETTING) {
                interrupted = true
                lingering = this
            } else {
                release()
            }
        }

        private fun release() {
            phase = Phase.DONE
            worker.removeCallbacks(onTimeout)
            if (lingering === this) lingering = null
            val service = proxy ?: return
            proxy = null
            service.unregisterApp()
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, service)
        }

        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            worker.post {
                val service = proxy as BluetoothHidDevice
                if (!isCurrent) {
                    adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, service)
                    return@post
                }
                this@Session.proxy = service
                hid = service
                register()
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            worker.post {
                phase = Phase.DONE
                if (isCurrent) lostService() else release()
            }
        }

        // The callbacks below already arrive on the worker thread, through the executor given to registerApp.

        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            Log.i(TAG, "registered=$registered phase=$phase current=$isCurrent interrupted=$interrupted")
            when (phase) {
                Phase.REGISTERING -> when {
                    !registered -> if (adapter?.isEnabled != true) timedOut()
                    interrupted -> {
                        interrupted = false
                        reset()
                    }
                    isCurrent -> becomeReady()
                    else -> release()
                }
                Phase.RESETTING -> if (!registered) {
                    interrupted = false
                    if (isCurrent) register() else release()
                }
                Phase.REGISTERED -> if (!registered && isCurrent) lostService()
                Phase.BINDING, Phase.DONE -> Unit
            }
        }

        private fun becomeReady() {
            phase = Phase.REGISTERED
            worker.removeCallbacks(onTimeout)
            if (host != null) return
            report(Status.Ready)
            callLastPc()
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            Log.i(TAG, "connection state=$state current=$isCurrent")
            if (!isCurrent) return
            when (state) {
                BluetoothProfile.STATE_CONNECTING -> report(Status.Connecting(device.name))
                BluetoothProfile.STATE_CONNECTED -> {
                    val old = host
                    if (old != null && old != device) { // Only one PC at a time: the one that the user picked.
                        val isPicked = device.address == prefs.getString(LAST_HOST, null)
                        hid?.disconnect(if (isPicked) old else device)
                        if (!isPicked) return
                    }
                    host = device
                    mayReconnect = true
                    attempts = 0
                    worker.removeCallbacks(reconnect)
                    pacer = newPacer()
                    claimedMs = null
                    reportId = HidGamepad.REPORT_ID
                    prefs.edit().putString(LAST_HOST, device.address).remove(IS_GUESS).apply()
                    reportConnected(device)
                    flush()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    // Ignore the old PC dropping off after switching to another one.
                    if (host != null && host != device) return
                    host = null
                    notConnected()
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            if (!isCurrent) return
            if (type == BluetoothHidDevice.REPORT_TYPE_INPUT) {
                val state = if (id.toInt() == reportId) latest else GamepadState()
                hid?.replyReport(device, type, id, HidGamepad.encode(state))
            } else {
                hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_UNSUPPORTED_REQ)
            }
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
            onOutput(device, id, data)
        }

        override fun onInterruptData(device: BluetoothDevice, reportId: Byte, data: ByteArray) =
            onOutput(device, reportId, data)

        private fun onOutput(device: BluetoothDevice, id: Byte, data: ByteArray) {
            if (!isCurrent || device != host || id.toInt() != HidGamepad.PC_APP_REPORT_ID || data.isEmpty()) return
            when (val said = data.last()) {
                ModeSync.BLUETOOTH_REPLACED, ModeSync.BLUETOOTH_FULL, ModeSync.BLUETOOTH_REMOVED -> {
                    val leave = when (said) {
                        ModeSync.BLUETOOTH_REMOVED -> ModeSync.Leave.REMOVED
                        ModeSync.BLUETOOTH_FULL -> ModeSync.Leave.FULL
                        else -> ModeSync.Leave.REPLACED
                    }
                    main.post { onReplaced?.invoke(leave) }
                    return
                }
                ModeSync.BLUETOOTH_WHO -> { // If this gets lost, the PC asks again.
                    hid?.sendReport(device, HidGamepad.PC_APP_REPORT_ID, HidGamepad.identity(phoneId, modes.kind))
                    return
                }
            }
            val told = ModeSync.decode(data.last())
            val moves = ModeSync.movesOf(data.last())
            if (moves != null) modes.wantsBack = false
            moves?.let(modes::hear)
            if (told != null) modes.hear(told)
            else claimedMs = if (moves != null || data.last().toInt() == 1) SystemClock.uptimeMillis() else null
            // As a plain controller, nothing else goes there, but the PC app has to know that it should stay away.
            if (modes.mode == Mode.PLAIN) hid?.sendReport(device, HidGamepad.PC_APP_REPORT_ID, encode(HidGamepad.PC_APP_REPORT_ID, GamepadState()))
            flush()
        }
    }

    private fun newPacer() = ReportPacer(REPORT_INTERVAL_MS, REPEAT_MS)

    private enum class Phase { BINDING, REGISTERING, RESETTING, REGISTERED, DONE }

    private companion object {
        const val TAG = "Padoru"
        // Measured: at 8 ms the radio falls behind and reports queue up, and at 15 ms the wait between them costs more.
        const val REPORT_INTERVAL_MS = 12L
        const val REPEAT_MS = 100L
        /** The PC app repeats itself every second. */
        const val CLAIM_MS = 3_000L
        const val REGISTER_TIMEOUT_MS = 20_000L
        const val SERVICE_TIMEOUT_MS = 5_000L
        const val RECONNECT_MS = 3_000L
        const val MAX_RECONNECT_MS = 20_000L
        const val LAST_HOST = "last_host"
        const val IS_GUESS = "is_guess"
        val SDP = BluetoothHidDeviceAppSdpSettings(
            "Padoru",
            "Phone gamepad",
            "Padoru",
            BluetoothHidDevice.SUBCLASS2_GAMEPAD,
            HidGamepad.descriptor,
        )
    }
}
