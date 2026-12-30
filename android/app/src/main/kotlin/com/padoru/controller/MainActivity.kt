package com.padoru.controller

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.padoru.controller.BluetoothGamepad.Status
import com.padoru.core.BluetoothPause
import com.padoru.core.CableProtocol
import com.padoru.core.ConnectionChooser
import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.GamepadState
import com.padoru.core.GamepadTransport
import com.padoru.core.Handover
import com.padoru.core.Idle
import com.padoru.core.Mode
import com.padoru.core.ModeSync
import com.padoru.core.PcList

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private lateinit var gamepad: BluetoothGamepad
    private lateinit var wifi: WifiGamepad
    private lateinit var usb: UsbGamepad
    private lateinit var modes: ModeSync
    private lateinit var pad: PadView
    private lateinit var statusText: TextView
    private var status: Status = Status.Starting
    private var wifiStatus: WifiGamepad.Status = WifiGamepad.Status.Searching

    private val main = Handler(Looper.getMainLooper())
    private val chooser = ConnectionChooser()
    private val idle = Idle()
    private val handover = Handover()
    private val bluetoothPause = BluetoothPause()

    /** The chosen connection. Null while the app isn't open. Until it works, [Handover.kept] is in use next to it. */
    private var connection: Connection? = null

    /** The one that worked when this looked last, or null. */
    private var inUse: Connection? = null
    private var held = GamepadState()

    /** The id of the only PC that may change the mode. */
    private var inCharge: String? = null
    private var isShown = false
    private var wasDark = false

    /** The PC has no place for this phone. It stays away until the user wants it back, or phones would keep taking turns. */
    private var isReplaced = false

    private var leave = ModeSync.Leave.REPLACED

    /** What to go back to if the user cancels pairing. */
    private var afterPermission: (() -> Unit)? = null
    private var wasRefused = false
    private var modeBeforePairing: Mode? = null

    private val bluetoothSwitched = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)
            if (state != BluetoothAdapter.STATE_ON) return
            agreeOnPc()
            startBluetooth()
        }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val look = Look.of(base)
        if (look == Look.SYSTEM) return
        applyOverrideConfiguration(Configuration().apply {
            fontScale = 0f // Not set, so it stays the user's.
            uiMode = if (look == Look.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        })
    }

    private fun isDark() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** When Android's theme changes, this only follows here, as starting over disconnects for a moment. */
    override fun onRestart() {
        super.onRestart()
        if (isDark() != wasDark) main.post(::recreate)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        wasDark = isDark()
        val app = application as PadoruApp
        modes = app.modes
        gamepad = app.gamepad
        wifi = app.wifi
        usb = app.usb
        pad = PadView(this) {
            held = it
            idle.update(it, SystemClock.uptimeMillis())
            for (used in setOfNotNull(connection, handover.kept, handover.helper)) transport(used)?.send(it)
        }
        val density = resources.displayMetrics.density
        statusText = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13f
            maxLines = 4
            maxWidth = (200 * density).toInt()
            minHeight = (48 * density).toInt()
            setOnClickListener { onStatusTapped() }
        }
        val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
        setContentView(
            FrameLayout(this).apply {
                addView(pad)
                addView(statusText, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            },
        )
        if (modes.mode.isBluetooth && !hasPermission()) requestPermissions(BLUETOOTH_PERMISSIONS, REQUEST_PERMISSION)
    }

    override fun onStart() {
        super.onStart()
        isShown = true
        isReplaced = false
        modes.wantsBack = false
        gamepad.onReplaced = { leaveTo(Connection.BLUETOOTH, it) }
        wifi.onReplaced = { leaveTo(Connection.WIFI, it) }
        usb.onReplaced = { leaveTo(Connection.WIRED, it) }
        gamepad.onStatus = ::showStatus
        wifi.onStatus = ::showWifiStatus
        usb.onChange = ::update
        usb.onNext = ::showNext
        usb.onLeaving = {
            handover.leave(Connection.WIRED)
            update()
        }
        modes.onAdopted = { main.post(::showAdopted) }
        registerReceiver(bluetoothSwitched, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        wifiStatus = WifiGamepad.Status.Searching
        usb.start()
        wifi.start() // In every mode, so that the PC can always say if the user changes it there.
        showMode()
    }

    override fun onStop() {
        isShown = false
        modes.onAdopted = null
        main.removeCallbacks(updateRunnable)
        unregisterReceiver(bluetoothSwitched)
        disconnect()
        gamepad.onReplaced = null
        wifi.onReplaced = null
        usb.onReplaced = null
        gamepad.onStatus = null
        wifi.onStatus = null
        usb.stop()
        usb.onChange = null
        usb.onNext = null
        usb.onLeaving = null
        super.onStop()
    }

    /** Lets go of everything. Only the cable stays open. */
    private fun disconnect() {
        pad.releaseAll()
        connection = null
        inUse = null
        used = emptySet()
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
        disconnect()
        showStatus()
    }

    private fun comeBack() {
        if (leave == ModeSync.Leave.REMOVED) modes.wantsBack = true
        isReplaced = false
        wifiStatus = WifiGamepad.Status.Searching
        status = Status.Starting
        wifi.start()
        showMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        usb.isInFront = hasFocus
        if (hasFocus) hideSystemBars() else pad.releaseAll()
        if (hasFocus) update() else main.postDelayed(updateRunnable, BluetoothPause.DELAY_MS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val then = afterPermission
        afterPermission = null
        agreeOnPc()
        startBluetooth()
        if (then == null) return
        if (hasPermission()) then()
        else if (!wasRefused && !shouldShowRequestPermissionRationale(BLUETOOTH_PERMISSIONS.first())) explainPermission()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        // Both the "turn on" and "make visible" prompts can switch Bluetooth on.
        startBluetooth()
        val before = modeBeforePairing
        if (requestCode == REQUEST_DISCOVERABLE) modeBeforePairing = null
        if (requestCode == REQUEST_DISCOVERABLE && resultCode == RESULT_CANCELED) {
            if (before != null) pickMode(before)
        } else if (requestCode == REQUEST_DISCOVERABLE) {
            AlertDialog.Builder(this)
                .setTitle(R.string.pair_new)
                .setMessage(R.string.pair_help)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }

    private val updateRunnable = Runnable { update() }

    /** Switches to the best connection there is. Repeats itself, as [ConnectionChooser] also goes by time. */
    private fun update() {
        main.removeCallbacks(updateRunnable)
        if (!isShown || isReplaced) return
        pauseBluetooth()
        val wifiState = when {
            wifi.target == null -> ConnectionChooser.Wifi.UNUSED
            wifiStatus == WifiGamepad.Status.Connected && wifi.isTethered -> ConnectionChooser.Wifi.TETHERED
            wifiStatus == WifiGamepad.Status.Connected -> ConnectionChooser.Wifi.CONNECTED
            wifiStatus is WifiGamepad.Status.Pairing -> ConnectionChooser.Wifi.PAIRING
            else -> ConnectionChooser.Wifi.SEARCHING
        }
        val bluetoothState = when {
            !hasPermission() || !gamepad.isSetUp -> ConnectionChooser.Bluetooth.UNAVAILABLE
            isOnBluetooth() && status is Status.Connected -> ConnectionChooser.Bluetooth.CONNECTED
            else -> ConnectionChooser.Bluetooth.READY
        }
        val now = SystemClock.uptimeMillis()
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
        inUse = if (isWorking) best else kept?.takeIf { it in working() }
        val pc = PcList.inCharge(modes.mode, usb.pcId, wifi.target?.id)
        if (pc != inCharge) {
            inCharge = pc
            usb.talkTo(pc)
            wifi.talkTo(pc)
        }
        useOnly(best, isWorking, kept)
        showStatus()
        main.postDelayed(updateRunnable, UPDATE_MS)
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

    /** Whether the user is in this app, including its own menus. */
    private fun isInFront() =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WindowInspector.getGlobalWindowViews().any { it.hasWindowFocus() }
        else hasWindowFocus()

    /** Whether the PC is on the cable, in the way that the user chose. */
    private fun isWired() = usb.pcName != null && when (modes.mode) {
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
    private fun isWorking(chosen: Connection) = when (chosen) {
        Connection.WIRED -> isWired()
        Connection.WIFI -> wifiStatus == WifiGamepad.Status.Connected && wifi.isLinked && !chooser.isWaiting // Then it's for tethering.
        Connection.BLUETOOTH -> (status as? Status.Connected)?.let { it.isXbox || modes.mode == Mode.PLAIN || handover.kept == null } ?: false
    }

    private fun isOnBluetooth() = connection == Connection.BLUETOOTH || handover.kept == Connection.BLUETOOTH || handover.helper == Connection.BLUETOOTH

    /** What works now stays until the next one does. */
    private fun holdOn() {
        inUse?.takeIf { it in working() }?.let(handover::start)
    }

    private var used = emptySet<Connection>()

    private fun useOnly(chosen: Connection, isWorking: Boolean, kept: Connection?) {
        val before = used
        used = setOfNotNull(chosen.takeIf { isWorking || it == Connection.BLUETOOTH }, kept, handover.helper)
        for (new in used - before) transport(new)?.send(held) // First, or a button that's held would be let go of for a moment.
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

    /** The user chose this here. */
    private fun pickMode(mode: Mode) {
        modes.pick(mode)
        showMode()
    }

    /** The user chose it on the PC. */
    private fun showAdopted() {
        if (!isShown) return
        Toast.makeText(this, getString(R.string.mode_adopted, nameOf(modes.mode)), Toast.LENGTH_LONG).show()
        showMode()
    }

    private fun showMode() {
        holdOn()
        agreeOnPc()
        wifi.modeChanged()
        usb.talkTo(inCharge) // Also tells it about the mode right away.
        chooser.reset(inUse)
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

    private fun nameOf(mode: Mode) = getString(
        when (mode) {
            Mode.AUTOMATIC -> R.string.mode_automatic
            Mode.WINUSB -> R.string.mode_winusb
            Mode.MIDI -> R.string.mode_midi
            Mode.TETHERING -> R.string.mode_tethering
            Mode.WIFI -> R.string.mode_wifi
            Mode.BLUETOOTH -> R.string.mode_bluetooth
            Mode.PLAIN -> R.string.mode_plain
        },
    )

    private fun transport(connection: Connection?): GamepadTransport? = when (connection) {
        Connection.WIRED -> usb
        Connection.WIFI -> wifi
        Connection.BLUETOOTH -> gamepad
        null -> null
    }

    private fun startBluetooth() {
        if (isOnBluetooth() && hasPermission() && !bluetoothPause.isPaused) gamepad.start()
    }

    private fun showWifiStatus(new: WifiGamepad.Status) {
        wifiStatus = new
        update()
    }

    private fun showStatus(new: Status) {
        if (new is Status.Connected && status !is Status.Connected) agreeOnPc() // It can be one that just paired.
        status = new
        update()
    }

    private fun showStatus() {
        if (isReplaced) statusText.setText(
            when (leave) {
                ModeSync.Leave.FULL -> R.string.status_full
                ModeSync.Leave.REMOVED -> R.string.status_removed
                ModeSync.Leave.REPLACED -> R.string.status_replaced
            },
        )
        else {
            val text = when (connection) {
                Connection.WIRED ->
                    if (isWired()) getString(R.string.status_wired, usb.pcName, nameOf(if (usb.isMidi) Mode.MIDI else Mode.WINUSB))
                    else if (modes.mode == Mode.AUTOMATIC) getString(R.string.status_cable_waiting)
                    else getString(if (modes.mode == Mode.MIDI) R.string.status_midi_waiting else R.string.status_winusb_waiting)
                Connection.WIFI -> if (chooser.isWaiting && wifiStatus == WifiGamepad.Status.Connected) getString(R.string.status_tethering_waiting) else wifiText()
                Connection.BLUETOOTH -> if (hasPermission()) bluetoothText() else getString(R.string.status_permission)
                null -> return
            }
            val meanwhile = modeInUse()?.takeIf { inUse != null && connection?.let(::isWorking) == false }
            val shown = if (meanwhile == null) text else getString(R.string.status_meanwhile, nameOf(meanwhile), text)
            // This is called all the time, and setting it again would draw the whole screen again.
            if (statusText.text.toString() != shown) statusText.text = shown
        }
    }

    private fun wifiText(): String {
        val pc = wifi.target?.name
        val now = wifiStatus
        return when {
            now == WifiGamepad.Status.Connected ->
                if (wifi.isTethered) getString(R.string.status_wired, pc, nameOf(Mode.TETHERING))
                else getString(R.string.status_wifi_connected, pc)
            now is WifiGamepad.Status.Pairing -> getString(R.string.status_wifi_pairing, pc, now.code.chunked(3).joinToString(" "))
            now == WifiGamepad.Status.Unanswered -> getString(R.string.status_wifi_unanswered, pc)
            now == WifiGamepad.Status.Unpaired -> getString(R.string.status_wifi_unpaired, pc)
            modes.mode == Mode.TETHERING -> getString(R.string.status_tethering_waiting)
            pc == null -> getString(R.string.status_ready)
            modes.mode == Mode.AUTOMATIC -> getString(R.string.status_automatic, pc)
            else -> getString(R.string.status_wifi_searching, pc)
        }
    }

    private fun bluetoothText() = when (val now = status) {
        Status.BluetoothOff -> getString(R.string.status_bluetooth_off)
        Status.Unsupported -> getString(R.string.status_unsupported)
        Status.Blocked -> getString(R.string.status_blocked)
        Status.Starting -> getString(R.string.status_starting)
        Status.Ready -> getString(R.string.status_ready)
        is Status.Unreachable -> getString(R.string.status_unreachable, nameOf(now.name))
        is Status.Connecting -> getString(R.string.status_connecting, nameOf(now.name))
        is Status.Connected -> getString(
            when {
                now.isXbox -> R.string.status_connected
                modes.mode == Mode.PLAIN -> R.string.status_plain
                else -> R.string.status_no_pc_app
            },
            nameOf(now.name),
        )
    }

    private fun nameOf(name: String?) = name ?: getString(R.string.unknown_device)

    private fun onStatusTapped() {
        if (isReplaced) {
            comeBack()
            return
        }
        val mode = modes.mode
        val choices = mutableListOf<Pair<String, () -> Unit>>()
        nextStep()?.let { choices += it }
        val used = modeInUse()?.takeIf { mode == Mode.AUTOMATIC }
        val automatic = getString(R.string.mode_automatic)
        choices += marked(if (used == null) automatic else getString(R.string.group_with_mode, automatic, nameOf(used)), mode == Mode.AUTOMATIC) to { pickMode(Mode.AUTOMATIC) }
        for ((title, options) in listOf(R.string.wired to WIRED, R.string.wireless to WIRELESS)) {
            val name = if (mode in options) getString(R.string.group_with_mode, getString(title), nameOf(mode)) else getString(title)
            choices += marked(name, mode in options) to { pickOption(title, options) }
        }
        choices += getString(R.string.pick_pc) to ::pickPc
        choices += getString(R.string.theme) to ::pickLook
        choose(R.string.connection, choices)
    }

    private fun pickLook() {
        val current = Look.of(this)
        choose(R.string.theme, Look.entries.map { look ->
            marked(getString(look.title), look == current) to {
                if (look != current) {
                    look.save(this)
                    recreate()
                }
            }
        })
    }

    /** What's connected right now, or null if nothing is. */
    private fun modeInUse(): Mode? = when (inUse) {
        Connection.WIRED -> if (usb.isMidi) Mode.MIDI else Mode.WINUSB
        Connection.WIFI -> if (wifi.isTethered) Mode.TETHERING else Mode.WIFI
        Connection.BLUETOOTH -> if (modes.mode == Mode.PLAIN) Mode.PLAIN else Mode.BLUETOOTH
        null -> null
    }

    private fun pickOption(title: Int, options: List<Mode>) =
        choose(title, options.map { marked(nameOf(it), it == modes.mode) to { choose(it) } })

    private fun marked(name: String, isCurrent: Boolean) = if (isCurrent) "$name  \u2713" else name

    /** Picks a mode, and shows the user what it needs from them. */
    private fun choose(mode: Mode) {
        pickMode(mode)
        // If the PC is on the cable, it first asks there, then says when it's time for the next step here.
        val isPcAsking = usb.pcName != null
        when (mode) {
            Mode.MIDI -> if (!isPcAsking) showNext(CableProtocol.Next.MIDI)
            Mode.TETHERING -> if (!isPcAsking && !wifi.isTethered) openTethering()
            Mode.WIFI -> if (wifi.target == null) pickPc()
            Mode.BLUETOOTH, Mode.PLAIN -> when {
                !hasPermission() -> askForPermission { choose(mode) }
                gamepad.isOff -> turnOnBluetooth()
                gamepad.lastPc == null -> pickPc()
            }
            Mode.AUTOMATIC, Mode.WINUSB -> Unit
        }
    }

    /** What the user can do about the connection not working, or null if there's nothing special. */
    private fun nextStep(): Pair<String, () -> Unit>? = when {
        connection == Connection.BLUETOOTH && !hasPermission() -> getString(R.string.fix_permission) to { askForPermission { choose(modes.mode) } }
        connection == Connection.BLUETOOTH && status == Status.BluetoothOff -> getString(R.string.fix_bluetooth_off) to ::turnOnBluetooth
        connection == Connection.BLUETOOTH && status == Status.Blocked -> getString(R.string.fix_blocked) to gamepad::start
        modes.mode == Mode.TETHERING && wifiStatus != WifiGamepad.Status.Connected -> getString(R.string.tether) to ::openTethering
        modes.mode == Mode.MIDI && !isWired() -> getString(R.string.fix_midi) to { showNext(CableProtocol.Next.MIDI) }
        else -> null
    }

    private fun turnOnBluetooth() = askAndroid(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQUEST_ENABLE)

    private fun askAndroid(question: Intent, code: Int) {
        try {
            startActivityForResult(question, code)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "no Bluetooth here", e) // The status says so too.
        }
    }

    /** @param then What the user wanted it for, once it's allowed. */
    private fun askForPermission(then: () -> Unit) {
        afterPermission = then
        wasRefused = shouldShowRequestPermissionRationale(BLUETOOTH_PERMISSIONS.first())
        requestPermissions(BLUETOOTH_PERMISSIONS, REQUEST_PERMISSION)
    }

    /** After two refusals, Android doesn't ask any more. Only settings can change it then. */
    private fun explainPermission() {
        AlertDialog.Builder(this).setMessage(R.string.permission_help)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)), Settings.ACTION_SETTINGS)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Each PC only once. How to connect to it is up to the mode. */
    private fun pickPc() {
        val mayUseBluetooth = hasPermission() && !gamepad.isOff
        val nearby = (wifi.nearby + wifi.paired + listOfNotNull(wifi.target)).filter { it.name.isNotEmpty() }.distinctBy { it.id }
        val computers = if (mayUseBluetooth) gamepad.pairedComputers else emptyList()
        val current = if (modes.mode.isBluetooth && mayUseBluetooth) gamepad.lastPc else null
        val choices = PcList.merge(nearby.map { it.name to it }, computers.map { nameOf(it.name) to it }).map { pc ->
            val isCurrent = if (current != null) pc.bluetooth == current else pc.wifi != null && pc.wifi?.id == wifi.target?.id
            marked(pc.name, isCurrent) to { usePc(pc) }
        }
        choose(R.string.pick_pc, choices + (getString(R.string.pair_new) to ::pairNewPc) + (getString(R.string.unpair) to ::pickPcToUnpair))
    }

    /** Android only lets the user change the phone's USB mode, so this gets them as close to it as possible. */
    private fun showNext(next: CableProtocol.Next) {
        if (next == CableProtocol.Next.TETHERING) {
            if (!wifi.isTethered) openTethering() // The user may have been faster. The page would only cover the controller.
            return
        }
        val hasPage = Build.MANUFACTURER.lowercase() in HAS_USB_PAGE
        val help = getString(if (next == CableProtocol.Next.MIDI) R.string.next_midi else R.string.next_files)
        val where = getString(if (hasPage) R.string.usb_in_settings else R.string.usb_in_notifications)
        val dialog = AlertDialog.Builder(this).setMessage("$help\n\n$where")
        if (hasPage) dialog.setPositiveButton(R.string.open_settings) { _, _ -> openUsbPage() }
        dialog.setNegativeButton(if (hasPage) android.R.string.cancel else android.R.string.ok, null).show()
    }

    /** The USB page itself is only for the system, but any app can open the one that leads there. */
    private fun openUsbPage() = openSettings(
        Intent().setClassName("com.android.settings", "com.android.settings.Settings\$ConnectedDeviceDashboardActivity"),
        Settings.ACTION_SETTINGS,
    )

    /** Android doesn't let apps turn it on by themselves. */
    private fun openTethering() = openSettings(Intent(TETHER_SETTINGS), Settings.ACTION_WIRELESS_SETTINGS)

    /** @param otherwise What to open on phones that don't have the page, or don't let apps open it. */
    private fun openSettings(page: Intent, otherwise: String) {
        try {
            startActivity(page)
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(otherwise))
        } catch (e: SecurityException) {
            startActivity(Intent(otherwise))
        }
    }

    private fun pickPcToUnpair() {
        val choices = mutableListOf<Pair<String, () -> Unit>>()
        for (pc in wifi.paired) {
            choices += nameOf(pc.name.ifEmpty { null }) to { unpair(pc) }
        }
        // Android doesn't let apps remove Bluetooth pairings.
        choices += getString(R.string.unpair_bluetooth) to { openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), Settings.ACTION_SETTINGS) }
        choose(R.string.unpair, choices)
    }

    private fun choose(title: Int, choices: List<Pair<String, () -> Unit>>) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(choices.map { it.first }.toTypedArray()) { _, index -> choices[index].second() }
            .show()
    }

    private fun unpair(pc: WifiGamepad.Pc) {
        wifi.unpair(pc)
        update()
        Toast.makeText(this, R.string.unpaired, Toast.LENGTH_LONG).show()
    }

    private fun usePc(pc: PcList.Entry<WifiGamepad.Pc, BluetoothDevice>) {
        val byWifi = pc.wifi
        val byBluetooth = pc.bluetooth
        if (byWifi != null) wifi.select(byWifi) else wifi.forgetTarget()
        if (byBluetooth != null) gamepad.pick(byBluetooth, isGuess = !modes.mode.isBluetooth) else if (hasPermission()) gamepad.forgetPc()
        wifiStatus = WifiGamepad.Status.Searching
        showMode()
        if (modes.mode.isBluetooth && byBluetooth == null) pairNewPc()
        else if (modes.mode == Mode.WIFI && byWifi == null) Toast.makeText(this, getString(R.string.open_there, pc.name), Toast.LENGTH_LONG).show()
    }

    private fun pairNewPc() {
        if (!hasPermission()) {
            askForPermission(::pairNewPc)
            return
        }
        if (!modes.mode.isBluetooth) {
            modeBeforePairing = modes.mode
            pickMode(Mode.BLUETOOTH)
        }
        gamepad.waitForNewPc()
        val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
            .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180)
        askAndroid(intent, REQUEST_DISCOVERABLE)
    }

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        BLUETOOTH_PERMISSIONS.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @Suppress("DEPRECATION") // The replacement needs Android 11.
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.run {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    private companion object {
        const val TAG = "Padoru"
        const val UPDATE_MS = 500L
        val WIRED = listOf(Mode.WINUSB, Mode.MIDI, Mode.TETHERING)
        val WIRELESS = listOf(Mode.WIFI, Mode.BLUETOOTH, Mode.PLAIN)

        /** Makers known to list USB among the connected devices in the settings. Others show something else there. */
        val HAS_USB_PAGE = setOf("google", "sony")

        /** Not in the public API, but has never changed. */
        const val TETHER_SETTINGS = "android.settings.TETHER_SETTINGS"
        const val REQUEST_PERMISSION = 1
        const val REQUEST_ENABLE = 2
        const val REQUEST_DISCOVERABLE = 3

        @SuppressLint("InlinedApi") // Only requested on Android 12+, where they exist.
        val BLUETOOTH_PERMISSIONS =
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
    }
}
