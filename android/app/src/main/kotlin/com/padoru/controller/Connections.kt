package com.padoru.controller

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.padoru.controller.BluetoothGamepad.Status
import com.padoru.core.BluetoothPause
import com.padoru.core.CableProtocol
import com.padoru.core.ComingBack
import com.padoru.core.ConnectionChooser
import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionStatus
import com.padoru.core.Feedback
import com.padoru.core.GamepadState
import com.padoru.core.GamepadTransport
import com.padoru.core.Handover
import com.padoru.core.Hint
import com.padoru.core.Idle
import com.padoru.core.Missing
import com.padoru.core.Mode
import com.padoru.core.ModeSync
import com.padoru.core.PcAppWatch
import com.padoru.core.PcList
import com.padoru.core.Words
import com.padoru.core.fixFor
import com.padoru.core.hintsFor
import com.padoru.core.lights
import com.padoru.core.missingFor

/**
 * Chooses the connection to the PC, switches between them, and sends input over the ones in use. It's for one screen, from
 * [start] to [stop], and only for the main thread. What the user sees and is asked is up to that screen.
 *
 * @param isInFront Whether the user is in this app, including its own menus.
 */
@SuppressLint("MissingPermission")
class Connections(private val context: Context, app: PadoruApp, private val isInFront: () -> Boolean) {
    private val modes = app.modes
    private val gamepad = app.gamepad
    private val wifi = app.wifi
    private val usb = app.usb

    /** Something changed that the user may see. Called all the time, also if it's nothing new. */
    var onChange: () -> Unit = {}

    /** All buttons have to be let go of now, while that can still be sent. */
    var onLetGo: () -> Unit = {}

    /** Called when the one in use is gone, and no other one works yet. */
    var onLost: () -> Unit = {}

    /** The user chose another mode on the PC. */
    var onAdopted: () -> Unit = {}

    /** The PC is waiting for the user to do this on the phone. */
    var onNext: (CableProtocol.Next) -> Unit = {}

    /** How hard the game wants each motor to run, from 0 to 255, on the connection in use. Said again and again while it goes on. */
    var onRumble: (large: Int, small: Int) -> Unit = { _, _ -> }

    private val main = Handler(Looper.getMainLooper())
    private val chooser = ConnectionChooser()
    private val idle = Idle()
    private val handover = Handover()
    private val bluetoothPause = BluetoothPause()

    /** How Bluetooth is doing. */
    var status: Status = Status.Starting
        private set
    var wifiStatus: WifiGamepad.Status = WifiGamepad.Status.Searching
        private set

    /** The chosen connection. Null while the app isn't open. Until it works, [Handover.kept] is in use next to it. */
    var connection: Connection? = null
        private set

    /** The one that worked when this looked last, or null. */
    var inUse: Connection? = null
        private set(value) {
            if (field == value) return
            field = value
            onRumble(0, 0) // The new one says it again if it goes on.
            if (value == null) onLost()
        }
    private var used = emptySet<Connection>()
    private var held = GamepadState()

    /** The id of the only PC that may change the mode. */
    private var inCharge: String? = null
    private var isShown = false

    /** The PC has no place for this phone. It stays away until the user wants it back, or phones would keep taking turns. */
    var isReplaced = false
        private set

    var leave = ModeSync.Leave.REPLACED
        private set

    /** What was used until [isReplaced]. */
    private var left: Mode? = null

    /** When the user asked to be back after the PC removed this phone, and whether pairing again for that is still to do. */
    private var wantedMs = 0L
    private var mayPairAgain = false

    /** Whether this phone knows that the PC removed or unpaired it, rather than only guessing. */
    private var wasRemoved = false

    /** What the PC said on each connection that works. */
    private val feedback = mutableMapOf<Connection, Feedback>()

    /** The player number that games know this phone by, or 0 if the PC didn't say one. */
    val player: Int
        get() {
            val used = inUse ?: return 0
            if (used == Connection.BLUETOOTH && (status as? Status.Connected)?.isXbox != true) return 0
            return feedback[used]?.player ?: 0
        }

    private val pcAppWatch = PcAppWatch()
    private var isPcAppMissing = false

    /** Since when nothing works. Null while something does. */
    private var nothingMs: Long? = null

    /** What [mode] needs on the PC that isn't there, or null. The user may still choose it, as it can come later. */
    fun missing(mode: Mode): Missing? =
        // A phone that's already on WinUSB can stay there. While this one is sent away, it doesn't look for the PC.
        if (isReplaced) null else missingFor(mode, isPcAppMissing, isAdminMissing = feedback.values.any { it.lacksAdmin } && modeInUse() != Mode.WINUSB)

    /** What the user can do if Automatic doesn't get anywhere. */
    fun hints(): List<Hint> {
        if (connection == null) return emptyList()
        // If only Bluetooth knows the PC, [hearsPcApp] takes any other one for it.
        val isOther = wifi.target == null && pcName != null && seenPc() == null && usb.pcName == null
        val waitedMs = nothingMs.let { if (it == null) 0 else SystemClock.uptimeMillis() - it }
        return hintsFor(summary(), isPcAppMissing || isOther, wifi.hasNetwork, seenPc() != null, wifiStatus == WifiGamepad.Status.Unanswered, waitedMs)
    }

    /** What the user has to do, which a tap leads to. See [fixFor]. */
    fun words(isInMenu: Boolean): Words? = lights(summary()).words ?: fixFor(hints(), isInMenu)

    /** The PC that this phone is for, if it's on the network now. */
    private fun seenPc() = pcName?.let { name -> wifi.nearby.find { PcList.isSame(it.name, name) } }

    /** Any sign of Padoru.exe. If the user chose a PC, it has to be that one. */
    private fun hearsPcApp() = usb.pcName != null || wifi.isLinked || (status as? Status.Connected)?.isXbox == true ||
        wifi.target.let { target -> wifi.nearby.any { target == null || it.id == target.id } }

    /** Whether a better connection that was lost is waited for, although another one works. */
    val isWaiting get() = chooser.isWaiting

    private val updateRunnable = Runnable { update() }

    private val bluetoothSwitched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            gamepad.lookAgain()
            if (intent.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED) { // Also starts in Windows.
                if (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0) == BluetoothDevice.BOND_BONDED) gamepad.acceptAll()
                return
            }
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)
            if (state != BluetoothAdapter.STATE_ON) return
            agreeOnPc()
            startBluetooth()
        }
    }

    fun start() {
        isShown = true
        isReplaced = false
        modes.wantsBack = false
        mayPairAgain = false
        wasRemoved = false
        left = null
        wantedMs = SystemClock.uptimeMillis()
        pcAppWatch.reset()
        isPcAppMissing = false
        gamepad.onReplaced = { leaveTo(Connection.BLUETOOTH, it) }
        wifi.onReplaced = { leaveTo(Connection.WIFI, it) }
        usb.onReplaced = { leaveTo(Connection.WIRED, it) }
        gamepad.onFeedback = { hear(Connection.BLUETOOTH, it) }
        wifi.onFeedback = { hear(Connection.WIFI, it) }
        usb.onFeedback = { hear(Connection.WIRED, it) }
        // Only the cable stays open while this phone is away. An old message can't do this, as they come in order there.
        usb.onTakenBack = { if (isReplaced && leave == ModeSync.Leave.REMOVED) goOn() }
        gamepad.onStatus = ::showStatus
        wifi.onStatus = ::showWifiStatus
        wifi.onNetwork = ::update
        usb.onChange = ::update
        usb.onNext = { onNext(it) }
        usb.onLeaving = {
            handover.leave(Connection.WIRED)
            update()
        }
        modes.onAdopted = { main.post(::showAdopted) }
        gamepad.lookAgain() // Nothing told this while it was closed.
        context.registerReceiver(bluetoothSwitched, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED) })
        wifiStatus = WifiGamepad.Status.Searching
        usb.start()
        modes.removedFrom?.let { // Without the user asking for it, the PC wouldn't take it back.
            isReplaced = true
            leave = ModeSync.Leave.REMOVED
            left = it
            onChange()
            return
        }
        wifi.start() // In every mode, so that the PC can always say if the user changes it there.
        showMode()
    }

    fun stop() {
        isShown = false
        modes.onAdopted = null
        main.removeCallbacks(updateRunnable)
        context.unregisterReceiver(bluetoothSwitched)
        disconnect()
        gamepad.onReplaced = null
        wifi.onReplaced = null
        usb.onReplaced = null
        gamepad.onFeedback = null
        wifi.onFeedback = null
        usb.onFeedback = null
        usb.onTakenBack = null
        gamepad.onStatus = null
        wifi.onStatus = null
        wifi.onNetwork = null
        usb.stop()
        usb.onChange = null
        usb.onNext = null
        usb.onLeaving = null
    }

    private fun hear(from: Connection, new: Feedback) {
        val before = player
        feedback[from] = new
        if (from == inUse) onRumble(new.large, new.small)
        if (player != before) onChange()
    }

    /** @param touchedMs When that was touched, by Android's uptime. */
    fun send(state: GamepadState, touchedMs: Long) {
        held = state
        idle.update(state, SystemClock.uptimeMillis())
        for (used in setOfNotNull(connection, handover.kept, handover.helper)) transport(used)?.send(state, touchedMs)
    }

    fun focusChanged(hasFocus: Boolean) {
        usb.isInFront = hasFocus
        if (hasFocus) {
            startBluetooth() // Allowed in settings that were only in front of the app, such as in split screen.
            update()
        } else main.postDelayed(updateRunnable, BluetoothPause.DELAY_MS)
    }

    /** See [BluetoothGamepad.mayLeave]. */
    fun mayLeave(may: Boolean) = gamepad.mayLeave(may)

    /** The user may have allowed Bluetooth. */
    fun permissionChanged() {
        agreeOnPc()
        startBluetooth()
    }

    /** The user chose this here. */
    fun pickMode(mode: Mode) {
        modes.pick(mode)
        modes.wantsBack = true // It may have been removed there, and choosing something here means to connect.
        if (mode.isBluetooth) gamepad.acceptAll()
        if (isReplaced) comeBack() else {
            // For the cable, only a tap on the words pairs.
            if (wifiStatus == WifiGamepad.Status.Unpaired) {
                askBack()
                mayPairAgain = mode == Mode.WIFI || mode == Mode.TETHERING || mode == Mode.AUTOMATIC
            }
            showMode()
        }
    }

    /** The user chose this PC. */
    fun use(pc: PcList.Entry<WifiGamepad.Pc, BluetoothDevice>) {
        val byWifi = pc.wifi
        val byBluetooth = pc.bluetooth
        if (byWifi != null) wifi.select(byWifi, isUsersChoice = true) else wifi.forgetTarget()
        if (byBluetooth != null) gamepad.pick(byBluetooth, isGuess = PcList.isGuess(modes.mode, hasWifi = byWifi != null)) else if (hasPermission()) gamepad.forgetPc()
        wifiStatus = WifiGamepad.Status.Searching
        modes.wantsBack = true // It may have been removed there, and choosing it here means to connect.
        if (isReplaced) comeBack() else showMode()
    }

    /** The user chose this PC for Bluetooth alone. Wi-Fi keeps its own. */
    fun useOverBluetooth(pc: BluetoothDevice) {
        modes.wantsBack = true // As above.
        gamepad.pick(pc, isGuess = false)
        if (isReplaced) comeBack()
    }

    /** For choosing another PC while this one doesn't want the phone. Call it again whenever the choice is shown. */
    fun lookForPcs() {
        if (isShown && isReplaced) wifi.look()
    }

    /** For when the PC doesn't know this phone any more. */
    fun pairAgain() {
        modes.wantsBack = true // It may have been removed there, and then Bluetooth and the cable need that too.
        wantedMs = SystemClock.uptimeMillis()
        wasRemoved = true
        val pc = wifi.target
        if (pc != null) wifi.select(pc, isForCable = true)
        else seenPc()?.let { wifi.select(it, isUsersChoice = true) } // Only known over Bluetooth until now, which stays set up.
        wifiStatus = WifiGamepad.Status.Searching
        showMode()
    }

    /** The Bluetooth pairing itself stays, as Android doesn't let apps remove it. This phone just doesn't call that PC any more. */
    fun unpair(pc: WifiGamepad.Pc) {
        val known = if (hasPermission()) gamepad.lastPcName else null
        if (PcList.isUnpairedToo(pc.name, isPicked = pc.id == wifi.target?.id, bluetoothName = known)) gamepad.refusePc()
        wifi.unpair(pc)
        update()
    }

    /** Lets go of everything. Only the cable stays open. */
    private fun disconnect() {
        onLetGo()
        connection = null
        inUse = null
        used = emptySet()
        feedback.clear()
        handover.stop()
        usb.use(false)
        wifi.use(false, isChosen = false)
        gamepad.stop()
        wifi.stop()
    }

    /** @param from The connection that the PC said it on, as it's an old message if this uses another one by now. */
    private fun leaveTo(from: Connection, leave: ModeSync.Leave) {
        if (!isShown || isReplaced || from !in setOf(connection, handover.kept, handover.helper)) return
        isReplaced = true
        this.leave = leave
        left = modeOf(from)
        if (leave == ModeSync.Leave.REMOVED && from == Connection.WIRED) modes.removedFrom = left // Elsewhere, the PC says it again.
        disconnect()
        onChange()
    }

    /** Tells the PC on every connection that the user wants this phone back, in case it was removed there. */
    private fun askBack() {
        modes.wantsBack = true
        wantedMs = SystemClock.uptimeMillis()
        wasRemoved = true
        mayPairAgain = true
    }

    /** Only once, or a no on the PC would be asked again. */
    private fun shouldPairAgain() = mayPairAgain && wifiStatus == WifiGamepad.Status.Unpaired && !isReplaced &&
        ComingBack.shouldPair(modes.mode, left, modes.wantsBack, SystemClock.uptimeMillis() - wantedMs)

    fun comeBack() {
        if (leave == ModeSync.Leave.REMOVED) askBack()
        goOn()
    }

    private fun goOn() {
        isReplaced = false
        pcAppWatch.reset()
        isPcAppMissing = false
        wifiStatus = WifiGamepad.Status.Searching
        status = Status.Starting
        wifi.start()
        showMode()
    }

    /** Switches to the best connection there is. Repeats itself, as [ConnectionChooser] also goes by time. */
    private fun update() {
        main.removeCallbacks(updateRunnable)
        if (isShown && isReplaced && leave == ModeSync.Leave.REMOVED) listenOnCable()
        if (!isShown || isReplaced) return
        if (shouldPairAgain()) {
            mayPairAgain = false
            pairAgain() // Leads here again.
            return
        }
        pauseBluetooth()
        val wifiState = when {
            wifi.target == null -> ConnectionChooser.Wifi.UNUSED
            wifiStatus == WifiGamepad.Status.Connected && wifi.isTethered -> ConnectionChooser.Wifi.TETHERED
            wifiStatus == WifiGamepad.Status.Connected -> ConnectionChooser.Wifi.CONNECTED
            wifi.isNetworkAllowed == false -> ConnectionChooser.Wifi.UNUSED
            wifi.isOnNewNetwork -> ConnectionChooser.Wifi.SEARCHING
            wifiStatus is WifiGamepad.Status.Pairing -> ConnectionChooser.Wifi.PAIRING
            else -> ConnectionChooser.Wifi.SEARCHING
        }
        val bluetoothState = when {
            !hasPermission() || !gamepad.isSetUp -> ConnectionChooser.Bluetooth.UNAVAILABLE
            isOnBluetooth() && status is Status.Connected -> ConnectionChooser.Bluetooth.CONNECTED
            else -> ConnectionChooser.Bluetooth.READY
        }
        val now = SystemClock.uptimeMillis()
        isPcAppMissing = pcAppWatch.isMissing(hearsPcApp(), now)
        val isIdle = idle.isIdle(now)
        wifi.mayMove = isIdle && modes.moves.up || chooser.isWaiting
        val best = chooser.choose(modes.mode, isWired(), wifiState, bluetoothState, isIdle, now, modes.moves)
        if (best != connection) {
            holdOn()
            Log.i(TAG, "connection: $connection to $best, mode=${modes.mode} wifi=$wifiState bluetooth=$bluetoothState wired=${isWired()}")
            connection = best
        }
        val before = handover.kept
        val isWorking = isWorking(best)
        val kept = handover.update(modes.mode, isWorking, working(), now, hasPermission() && gamepad.isSetUp)
        if (kept != before) Log.i(TAG, "kept: $before to $kept, helper=${handover.helper}")
        feedback.keys.retainAll(working())
        inUse = if (isWorking) best else kept?.takeIf { it in working() }
        nothingMs = if (inUse != null) null else nothingMs ?: now
        val pc = PcList.inCharge(modes.mode, usb.pcId, wifi.target?.id)
        if (pc != inCharge) {
            inCharge = pc
            usb.talkTo(pc)
            wifi.talkTo(pc)
        }
        useOnly(best, isWorking, kept)
        onChange()
        main.postDelayed(updateRunnable, UPDATE_MS)
    }

    /** The user may add this phone there, also if the app was opened again since the PC removed it. */
    private fun listenOnCable() {
        val pc = usb.pcId
        if (pc == null || pc == inCharge) return
        inCharge = pc
        usb.talkTo(pc)
    }

    private fun pauseBluetooth() {
        val isConnected = isOnBluetooth() && status is Status.Connected
        if (!bluetoothPause.update(isInFront(), isConnected, SystemClock.uptimeMillis(), usb.isNew)) return
        if (bluetoothPause.isPaused) {
            gamepad.stop()
            status = Status.Starting
        } else {
            startBluetooth()
        }
    }

    /** Whether the PC is on the cable, in the way that the user chose. */
    fun isWired() = usb.pcName != null && when (modes.mode) {
        Mode.AUTOMATIC -> true
        Mode.WINUSB -> !usb.isMidi
        Mode.MIDI -> usb.isMidi
        else -> false
    }

    /** Everything that could send input to the PC now, chosen or not. */
    private fun working() = setOfNotNull(
        Connection.WIRED.takeIf { usb.pcName != null },
        Connection.WIFI.takeIf { wifi.isLinked },
        Connection.BLUETOOTH.takeIf { status is Status.Connected },
    )

    /** Whether it works in the way that the user chose, which the PC also takes. */
    fun isWorking(chosen: Connection) = when (chosen) {
        Connection.WIRED -> isWired()
        Connection.WIFI -> wifiStatus == WifiGamepad.Status.Connected && wifi.isLinked && !chooser.isWaiting // Then it's for tethering.
        Connection.BLUETOOTH -> (status as? Status.Connected)?.let { it.isXbox || modes.mode == Mode.PLAIN || handover.kept == null } ?: false
    }

    /** What's connected right now, or null if nothing is. */
    fun modeInUse(): Mode? = inUse?.let(::modeOf)

    private fun modeOf(connection: Connection) = when (connection) {
        Connection.WIRED -> if (usb.isMidi) Mode.MIDI else Mode.WINUSB
        Connection.WIFI -> if (wifi.isTethered) Mode.TETHERING else Mode.WIFI
        Connection.BLUETOOTH -> if (modes.mode == Mode.PLAIN) Mode.PLAIN else Mode.BLUETOOTH
    }

    /** The name of the PC that this phone is for, or null if none was chosen. */
    val pcName: String?
        get() {
            val byWifi = wifi.target?.name?.ifEmpty { null }
            val byBluetooth = if (hasPermission() && !gamepad.isOff) gamepad.lastPcName else null
            val isBluetooth = modes.mode.isBluetooth || inUse == Connection.BLUETOOTH
            return usb.pcName?.takeIf { inUse == Connection.WIRED } ?: (if (isBluetooth) byBluetooth ?: byWifi else byWifi ?: byBluetooth) ?: usb.pcName
        }

    /** What the lights go by. */
    fun summary() = ConnectionStatus(
        modes.mode,
        connection,
        isWorking = connection?.let(::isWorking) ?: false,
        inUse = modeInUse(),
        wifi = when {
            wifi.target == null -> ConnectionStatus.Wifi.NONE
            wifiStatus == WifiGamepad.Status.Connected -> ConnectionStatus.Wifi.CONNECTED
            wifi.isOnNewNetwork -> ConnectionStatus.Wifi.NEW_NETWORK
            wifi.isNetworkAllowed == false -> ConnectionStatus.Wifi.REFUSED_NETWORK
            wifiStatus == WifiGamepad.Status.Unpaired -> ConnectionStatus.Wifi.UNPAIRED
            wifiStatus is WifiGamepad.Status.Pairing -> ConnectionStatus.Wifi.PAIRING
            else -> ConnectionStatus.Wifi.SEARCHING
        },
        bluetooth = when {
            !hasPermission() -> ConnectionStatus.Bluetooth.NO_PERMISSION
            gamepad.isOff || status == Status.BluetoothOff -> ConnectionStatus.Bluetooth.OFF
            status == Status.Blocked -> ConnectionStatus.Bluetooth.BLOCKED
            status == Status.Unsupported -> ConnectionStatus.Bluetooth.UNSUPPORTED
            else -> ConnectionStatus.Bluetooth.FINE
        },
        isBluetoothSetUp = if (hasPermission() && !gamepad.isOff) gamepad.isSetUp else gamepad.isRemembered,
        hasBluetoothPc = !hasPermission() || gamepad.isOff || gamepad.lastPc != null,
        cable = if (usb.pcName != null) modeOf(Connection.WIRED) else Mode.TETHERING.takeIf { wifi.isTethered },
        isWaiting = chooser.isWaiting,
        leave = leave.takeIf { isReplaced },
        left = left,
        isStillRemoved = wasRemoved && modes.wantsBack && SystemClock.uptimeMillis() - wantedMs >= ANSWER_MS,
        isComingBack = mayPairAgain && SystemClock.uptimeMillis() - wantedMs < ANSWER_MS,
        isOverdue = SystemClock.uptimeMillis() - wantedMs >= CABLE_MS && usb.pluggedMs.let { it != null && SystemClock.uptimeMillis() - it >= CABLE_MS },
        isOffNetwork = !wifi.hasNetwork,
    )

    private fun isOnBluetooth() = connection == Connection.BLUETOOTH || handover.kept == Connection.BLUETOOTH || handover.helper == Connection.BLUETOOTH

    /** What works now stays until the next one does. */
    private fun holdOn() {
        inUse?.takeIf { it in working() }?.let(handover::start)
    }

    private fun useOnly(chosen: Connection, isWorking: Boolean, kept: Connection?) {
        val before = used
        used = setOfNotNull(chosen.takeIf { isWorking || it == Connection.BLUETOOTH }, kept, handover.helper)
        for (new in used - before) transport(new)?.send(held, SystemClock.uptimeMillis()) // First, or a button that's held would be let go of for a moment.
        usb.use(Connection.WIRED in used)
        wifi.use(Connection.WIFI in used, isChosen = chosen == Connection.WIFI)
        if (Connection.BLUETOOTH in used) {
            // Only once. If it's off or doesn't work, that's reported, which leads here again.
            if (Connection.BLUETOOTH !in before) startBluetooth()
        } else if (Connection.BLUETOOTH in before) {
            gamepad.stop()
            status = Status.Starting
        }
    }

    /** The user chose it on the PC. */
    private fun showAdopted() {
        if (!isShown) return
        onAdopted()
        showMode()
    }

    private fun showMode() {
        holdOn()
        agreeOnPc()
        wifi.modeChanged()
        usb.talkTo(inCharge) // Also tells it about the mode right away.
        chooser.reset(inUse)
        nothingMs = null
        idle.reset() // It was the user who changed something, so nothing has to wait.
        update()
    }

    /** Wi-Fi and Bluetooth each remember a PC. This makes that the same one, as the phone is only for one at a time. */
    private fun agreeOnPc() {
        if (!hasPermission() || gamepad.isOff) return
        val picked = wifi.target
        val known = gamepad.lastPc
        val name = picked?.name ?: usb.pcName
        if (known != null && name != null && (name.isEmpty() || PcList.isSame(name, known.name.orEmpty()))) return
        if (known != null && (picked == null || modes.mode.isBluetooth)) {
            val same = wifi.paired.firstOrNull { PcList.isSame(it.name, known.name.orEmpty()) }
            if (same != null) wifi.select(same) else if (picked != null) wifi.forgetTarget()
        } else if (name != null) {
            val same = gamepad.pairedComputers.singleOrNull { PcList.isSame(name, it.name.orEmpty()) }
            if (same != null) gamepad.pick(same, isGuess = true) else if (known != null) gamepad.forgetPc()
        }
    }

    private fun transport(connection: Connection?): GamepadTransport? = when (connection) {
        Connection.WIRED -> usb
        Connection.WIFI -> wifi
        Connection.BLUETOOTH -> gamepad
        null -> null
    }

    fun startBluetooth() {
        if (isOnBluetooth() && hasPermission() && !bluetoothPause.isPaused) gamepad.start()
    }

    private fun showWifiStatus(new: WifiGamepad.Status) {
        wifiStatus = new
        update()
    }

    private fun showStatus(new: Status) {
        if (new is Status.Connected && status !is Status.Connected) agreeOnPc() // It can be one that just paired.
        // Another version of the PC app may come next, which doesn't say anything.
        if ((status as? Status.Connected)?.isXbox == true && (new as? Status.Connected)?.isXbox != true) feedback -= Connection.BLUETOOTH
        status = new
        update()
    }

    fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        BLUETOOTH_PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    companion object {
        private const val TAG = "Padoru"
        private const val UPDATE_MS = 500L

        /** How long a PC that can hear this phone takes at most to take it back. */
        private const val ANSWER_MS = 6000L

        /** The same for the cable, which first has to change its USB mode. */
        private const val CABLE_MS = 10_000L

        @SuppressLint("InlinedApi") // Only requested on Android 12+, where they exist.
        val BLUETOOTH_PERMISSIONS =
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
    }
}
