package com.padoru.controller

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.padoru.controller.BluetoothGamepad.Status
import com.padoru.core.CableProtocol
import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.Hint
import com.padoru.core.Light
import com.padoru.core.Missing
import com.padoru.core.Mode
import com.padoru.core.Page
import com.padoru.core.PcList
import com.padoru.core.RowState
import com.padoru.core.Words
import com.padoru.core.isTetheringInTheWay
import com.padoru.core.lights
import com.padoru.core.meanwhile
import com.padoru.core.rowStates
import com.padoru.core.stateOf
import com.padoru.core.withoutAutomatic

/** The pages about connecting, and what choosing something there does. */
@SuppressLint("MissingPermission")
class ConnectionPage(private val context: Context, app: PadoruApp, private val connections: Connections, private val screen: Screen) {

    /** What only the activity can do. */
    interface Screen {
        fun open(page: Page)

        /** Closes the page that's open. */
        fun back()

        /** @param then What the user wanted it for, once it's allowed. */
        fun askForPermission(then: () -> Unit)
        fun turnOnBluetooth()

        /** The answer goes to [answeredVisible]. */
        fun askToBeVisible(question: Intent)

        /** @param otherwise What to open on phones that don't have the page, or don't let apps open it. */
        fun openSettings(page: Intent, otherwise: String)
    }

    private val gamepad = app.gamepad
    private val wifi = app.wifi
    private val usb = app.usb
    private val modes = app.modes

    /** What to go back to if the user cancels pairing. */
    private var modeBeforePairing: Mode? = null

    fun titleOf(page: Page) = text(
        when (page) {
            Page.CONNECTION -> R.string.connection
            Page.BLUETOOTH -> R.string.bluetooth
            Page.CABLE -> R.string.cable
            Page.PCS -> R.string.pick_pc
            Page.UNPAIR -> R.string.unpair
            Page.NETWORK -> R.string.network
            Page.HELP_WINUSB -> R.string.how_winusb
            Page.HELP_MIDI -> R.string.fix_midi
            Page.HELP_FILES -> R.string.files_title
            Page.HELP_PAIR -> R.string.pair_new
            Page.HELP_PERMISSION -> R.string.fix_permission
            Page.LAYOUT -> R.string.layout
            Page.PROFILE -> R.string.edit
            Page.NEW -> R.string.new_layout
            Page.IMPORT -> R.string.import_layout
            Page.RENAME -> R.string.rename
            Page.DELETE -> R.string.delete_layout
            Page.BACKUP -> R.string.backup
            Page.BACKUPS -> R.string.backups
            Page.MACROS -> R.string.macros
            Page.SETTINGS -> R.string.settings
            Page.THEME -> R.string.theme
            Page.HELP, Page.ANSWER -> R.string.help
        },
    )

    fun rows(page: Page): List<Row> = when (page) {
        Page.CONNECTION -> overview()
        Page.BLUETOOTH -> notes(page) + bluetoothRows()
        Page.CABLE -> notes(page) + cableRows()
        Page.PCS -> pcs()
        Page.UNPAIR -> pairedPcs()
        Page.NETWORK -> networkRows()
        Page.HELP_WINUSB -> listOf(note("steps", text(R.string.how_winusb_steps)), note("again", text(R.string.how_winusb_again)))
        Page.HELP_MIDI -> usbHelp(R.string.next_midi)
        Page.HELP_FILES -> usbHelp(R.string.next_files)
        Page.HELP_PAIR -> listOf(note("steps", text(R.string.pair_help)))
        Page.HELP_PERMISSION -> listOf(
            note("steps", text(R.string.permission_help)),
            Row("open", text(R.string.open_settings), end = End.ARROW).onTap {
                screen.openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null)), Settings.ACTION_SETTINGS)
            },
        )
        Page.LAYOUT, Page.PROFILE, Page.NEW, Page.IMPORT, Page.RENAME, Page.DELETE, Page.BACKUP, Page.BACKUPS, Page.MACROS, Page.SETTINGS, Page.THEME, Page.HELP, Page.ANSWER -> emptyList()
    }

    private fun overview(): List<Row> {
        val summary = connections.summary()
        val lights = lights(summary)
        val states = rowStates(summary)
        val isAutomatic = modes.mode == Mode.AUTOMATIC
        fun kind(key: Any, title: Int, icon: Int, light: Light, state: RowState, how: Mode? = null, end: End = End.ARROW, missing: Missing? = null): Row {
            val name = text(if (missing == null) textOf(state) else R.string.missing_pc_app)
            val color = when (light) {
                Light.USE -> R.color.light_use
                Light.BUSY -> R.color.light_busy
                Light.ASK -> R.color.light_ask
                Light.OFF, Light.READY -> R.color.soft
            }
            return Row(
                key, text(title), if (how == null || state != RowState.USE) name else text(R.string.group_with_mode, name, nameOf(how)), icon,
                color = if (state == RowState.CODE) R.color.soft else color, // Nothing is wrong, it's only the next step.
                iconColor = when (light) {
                    Light.OFF -> R.color.light_off
                    Light.READY -> R.color.text
                    else -> color
                },
                end = end, isDim = missing != null,
            )
        }
        val isHeld = isTetheringInTheWay(modes.mode, connections.modeInUse(), wifi.isSharing)
        val words = connections.words(isInMenu = true)
        val note = when {
            words != null -> noteOf(words)
            isAutomatic -> null
            isHeld -> note("tethered", text(if (modes.mode == Mode.WIFI) R.string.wifi_tethered else R.string.winusb_tethered))
            !summary.isWorking || meanwhile() != null -> note("status", statusText())
            else -> null
        }
        // With Automatic on there's nothing to choose, so its own line says how it's going.
        val kinds = listOf(
            // There's only one kind of Wi-Fi, so it's chosen right here.
            kind(
                Mode.WIFI, R.string.mode_wifi, R.drawable.ic_wifi, lights.wifi, states.wifi, end = if (modes.mode == Mode.WIFI) End.CHOSEN else End.NOT_CHOSEN,
                missing = connections.missing(Mode.WIFI).takeIf { lights.wifi == Light.OFF || lights.wifi == Light.READY },
            ).onTap { choose(Mode.WIFI) },
            kind(Page.BLUETOOTH, R.string.bluetooth, R.drawable.ic_bluetooth, lights.bluetooth, states.bluetooth).onTap { screen.open(Page.BLUETOOTH) },
            kind(Page.CABLE, R.string.cable, R.drawable.ic_cable, lights.cable, states.cable, summary.inUse).onTap { screen.open(Page.CABLE) },
        )
        return listOfNotNull(
            Row(
                "automatic", text(R.string.mode_automatic), text(if (isAutomatic) R.string.automatic_on_help else R.string.automatic_help), end = if (isAutomatic) End.ON else End.OFF,
                status = if (isAutomatic) automaticStatus(words != null) else null,
                statusColor = if (summary.inUse != null) R.color.light_use else if (connections.pcName != null) R.color.light_busy else R.color.text,
            ).onTap {
                pick(if (modes.mode == Mode.AUTOMATIC) withoutAutomatic(connections.summary()) else Mode.AUTOMATIC)
            },
            note,
            if (isHeld) Row("tether", text(R.string.tether_off), end = End.ARROW).onTap(::openTethering) else null,
        ) + kinds.takeIf { !isAutomatic }.orEmpty() + listOfNotNull(
            pcRow(),
            networkRow(),
        )
    }

    /** How it's going, below the name of Automatic. If it doesn't get anywhere, with what the user can check. */
    private fun automaticStatus(hasWords: Boolean): String? {
        val hints = connections.hints()
        return when {
            hints.isNotEmpty() -> (listOf(connections.pcName?.let { text(R.string.status_hints, it) } ?: text(R.string.status_ready)) + hints.mapNotNull(::textOf)).joinToString(" ")
            hasWords -> null // They're in a line of their own, as they can be tapped.
            else -> statusText().replace(":\n", ": ").replace("\n", ", ")
        }
    }

    /** Null if something else on the page says it. */
    private fun textOf(hint: Hint) =
        when (hint) {
            Hint.PC_APP -> R.string.hint_pc_app
            Hint.SAME_NETWORK -> R.string.hint_same_network
            Hint.REFUSED_NETWORK -> R.string.hint_refused_network
            Hint.NETWORK -> R.string.hint_network
            Hint.UNANSWERED -> R.string.hint_unanswered
            Hint.BLUETOOTH_PC -> R.string.hint_bluetooth_pc
            Hint.BLUETOOTH_OFF -> R.string.hint_bluetooth_off
            Hint.PERMISSION, Hint.PAIR, Hint.NO_PC -> null
            Hint.CABLE -> R.string.hint_cable
        }?.let { text(it) }

    /** What the user has to do about this connection. How it's going is on the page before. */
    private fun notes(page: Page): List<Row> {
        val summary = connections.summary()
        val lights = lights(summary)
        val states = rowStates(summary)
        val state = if (page == Page.BLUETOOTH) states.bluetooth else states.cable
        lights.words?.let { if (stateOf(it) == state) return listOf(noteOf(it)) }
        // Games then don't see the kind of controller that was chosen.
        val isPlain = page == Page.BLUETOOTH && modes.mode != Mode.PLAIN && (connections.status as? Status.Connected)?.isXbox == false
        return if (isPlain) listOf(note("status", bluetoothText())) else emptyList()
    }

    private fun networkRow(): Row? {
        if (!wifi.hasNetwork) return null
        val state = when (wifi.isNetworkAllowed) {
            true -> R.string.network_used
            false -> R.string.network_not_used
            null -> R.string.state_new_network
        }
        return Row("network", text(R.string.network), text(state), end = End.ARROW).onTap { screen.open(Page.NETWORK) }
    }

    /** Asks whether to use Wi-Fi where this phone is. */
    private fun networkRows(): List<Row> {
        if (!wifi.hasNetwork) return listOf(note("none", text(R.string.network_none)))
        fun answer(isAllowed: Boolean, title: Int, help: Int) =
            Row("allow$isAllowed", text(title), text(help), end = if (wifi.isNetworkAllowed == isAllowed) End.CHOSEN else End.NOT_CHOSEN).onTap {
                wifi.allowNetwork(isAllowed)
                screen.back()
            }
        return listOf(
            note("question", text(R.string.network_question)),
            answer(true, R.string.network_yes, R.string.network_yes_help),
            answer(false, R.string.network_no, R.string.network_no_help),
        )
    }

    private fun bluetoothRows() = listOfNotNull(
        choice(Mode.BLUETOOTH, R.string.xinput, R.string.xinput_help),
        choice(Mode.PLAIN, R.string.directinput, R.string.directinput_help),
        // Otherwise the note at the top does the same.
        if (!connections.hasPermission()) Row("allow", text(R.string.fix_permission), end = End.ARROW).onTap { screen.askForPermission {} } else null,
        if (connections.hasPermission() && gamepad.isOff) Row("on", text(R.string.fix_bluetooth_off), end = End.ARROW).onTap(screen::turnOnBluetooth) else null,
    )

    private fun cableRows() = listOfNotNull(
        if (connections.missing(Mode.MIDI) == Missing.PC_APP) note("missing", text(R.string.missing_pc_app)) else null,
        choice(Mode.WINUSB, R.string.mode_winusb, R.string.winusb_help),
        choice(Mode.MIDI, R.string.mode_midi, R.string.midi_help),
        choice(Mode.TETHERING, R.string.mode_tethering, R.string.tethering_help),
        if (modes.mode == Mode.TETHERING && connections.wifiStatus != WifiGamepad.Status.Connected && !wifi.isSharing) Row("tether", text(R.string.tether), end = End.ARROW).onTap(::openTethering) else null,
        if (modes.mode == Mode.MIDI && !connections.isWired()) Row("midi", text(R.string.fix_midi), end = End.ARROW).onTap { screen.open(Page.HELP_MIDI) } else null,
        Row("winusb", text(R.string.how_winusb), end = End.ARROW).onTap { screen.open(Page.HELP_WINUSB) },
    )

    /** Dim if it can't work now. If the PC only wasn't found, it can still be chosen, as this phone can be wrong about that. */
    private fun choice(mode: Mode, title: Int, help: Int): Row {
        val missing = connections.missing(mode)
        val detail = when (missing) {
            null -> help
            // On the cable's page it's the same for all, so that's said once at the top.
            Missing.PC_APP -> if (mode.isBluetooth) R.string.missing_pc_app else help
            Missing.ADMIN -> R.string.missing_admin
        }
        val row = Row(mode, text(title), text(detail), end = if (modes.mode == mode) End.CHOSEN else End.NOT_CHOSEN, isDim = missing != null)
        return if (missing == Missing.ADMIN) row else row.onTap { choose(mode) }
    }

    private fun pcRow() = Row("pc", text(R.string.pc), connections.pcName ?: text(R.string.pc_none), R.drawable.ic_pc, iconColor = R.color.text, end = End.ARROW)
        .onTap { screen.open(Page.PCS) }

    /** Each PC only once. How to connect to it is up to the mode. */
    private fun pcs(): List<Row> {
        connections.lookForPcs()
        val mayUseBluetooth = connections.hasPermission() && !gamepad.isOff
        val nearby = wifi.nearby
        val there = nearby.map { it.id }.toSet()
        val known = PcList.withoutOld(
            (nearby + wifi.paired + listOfNotNull(wifi.target)).filter { it.name.isNotEmpty() }.distinctBy { it.id },
            name = { it.name }, isThere = { it.id in there }, isPicked = { it.id == wifi.target?.id },
        )
        val computers = if (mayUseBluetooth) gamepad.pairedComputers else emptyList()
        val current = if (mayUseBluetooth && (modes.mode.isBluetooth || wifi.target == null)) gamepad.lastPc else null
        val found = PcList.merge(known.map { it.name to it }, computers.map { nameOf(it.name) to it }).map { pc ->
            val isCurrent = if (current != null) pc.bluetooth == current else pc.wifi != null && pc.wifi?.id == wifi.target?.id
            Row(pc.wifi?.id ?: pc.bluetooth?.address ?: pc.name, pc.name, icon = R.drawable.ic_pc, iconColor = R.color.text, end = if (isCurrent) End.CHOSEN else End.NOT_CHOSEN, isName = true).onTap { use(pc) }
        }
        return found.ifEmpty { listOf(note("none", text(R.string.pcs_none))) } +
            Row("pair", text(R.string.pair_new), end = End.ARROW).onTap(::pairNewPc) +
            Row("unpair", text(R.string.unpair), end = End.ARROW).onTap { screen.open(Page.UNPAIR) }
    }

    /** One row for each name, as the same PC can be remembered more than once. See [PcList.withoutOld]. */
    private fun pairedPcs() = wifi.paired.groupBy { it.name.lowercase().ifEmpty { it.id } }.values.map { same ->
        val pc = same.first()
        Row(pc.id, nameOf(pc.name.ifEmpty { null }), text(R.string.mode_wifi), R.drawable.ic_pc, iconColor = R.color.text, isName = true).onTap {
            same.forEach(connections::unpair)
            say(text(R.string.unpaired))
        }
    } + bluetoothSettings()

    /** Android doesn't let apps remove Bluetooth pairings. */
    private fun bluetoothSettings() = Row("bluetooth", text(R.string.unpair_bluetooth), end = End.ARROW)
        .onTap { screen.openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS), Settings.ACTION_SETTINGS) }

    /** Whether [openUsbPage] leads to where the USB mode is chosen. */
    val hasUsbPage get() = Build.MANUFACTURER.lowercase() in HAS_USB_PAGE

    /** The page itself is only for the system, but any app can open the one that leads there. */
    fun openUsbPage() = screen.openSettings(Intent().setClassName("com.android.settings", "com.android.settings.Settings\$ConnectedDeviceDashboardActivity"), Settings.ACTION_SETTINGS)

    private fun usbHelp(what: Int): List<Row> {
        val hasPage = hasUsbPage
        return listOfNotNull(
            note("steps", text(what)),
            note("where", text(if (hasPage) R.string.usb_in_settings else R.string.usb_in_notifications)),
            if (hasPage) Row("open", text(R.string.open_settings), end = End.ARROW).onTap(::openUsbPage) else null,
        )
    }

    private fun note(key: String, what: String) = Row(key, what, isNote = true)

    private fun noteOf(words: Words): Row {
        val row = Row("words", textOf(words), color = if (words == Words.CODE) R.color.text else R.color.light_ask, isNote = true)
        return if (words == Words.CODE || words == Words.UNSUPPORTED || words == Words.ADD) row else row.onTap { solve(words) }
    }

    fun textOf(words: Words) = when (words) {
        Words.CODE -> text(R.string.words_code, (connections.wifiStatus as? WifiGamepad.Status.Pairing)?.code.orEmpty().chunked(3).joinToString(" "))
        Words.REMOVED -> text(R.string.words_removed)
        Words.FULL -> text(R.string.words_full)
        Words.REPLACED -> text(R.string.words_replaced)
        Words.PERMISSION -> text(R.string.words_permission)
        Words.BLUETOOTH_OFF -> text(R.string.words_bluetooth_off)
        Words.BLOCKED -> text(R.string.words_blocked)
        Words.UNSUPPORTED -> text(R.string.words_unsupported)
        Words.UNPAIRED -> text(R.string.words_unpaired)
        Words.ADD -> text(R.string.words_add)
        Words.NEW_NETWORK -> text(R.string.words_new_network)
        Words.REFUSED_NETWORK -> text(R.string.words_refused_network)
    }

    private fun textOf(state: RowState) = when (state) {
        RowState.USE -> R.string.state_use
        RowState.READY -> R.string.state_ready
        RowState.CONNECTING -> R.string.state_connecting
        RowState.NOT_SET_UP -> R.string.state_not_set_up
        RowState.NOT_CONNECTED -> R.string.state_not_connected
        RowState.CODE -> R.string.state_code
        RowState.REMOVED -> R.string.state_removed
        RowState.FULL -> R.string.state_full
        RowState.REPLACED -> R.string.state_replaced
        RowState.NOT_ALLOWED -> R.string.state_not_allowed
        RowState.TURNED_OFF -> R.string.state_turned_off
        RowState.BLOCKED -> R.string.state_blocked
        RowState.UNSUPPORTED -> R.string.state_unsupported
        RowState.UNPAIRED -> R.string.state_unpaired
        RowState.ADD -> R.string.state_add
        RowState.NEW_NETWORK -> R.string.state_new_network
        RowState.REFUSED_NETWORK -> R.string.state_refused_network
    }

    /** Does what [words] say. */
    fun solve(words: Words?) {
        when (words) {
            Words.REMOVED, Words.FULL, Words.REPLACED -> connections.comeBack()
            Words.PERMISSION -> screen.askForPermission { choose(modes.mode) }
            Words.BLUETOOTH_OFF -> screen.turnOnBluetooth()
            Words.BLOCKED -> gamepad.start()
            Words.UNPAIRED -> connections.pairAgain()
            Words.NEW_NETWORK, Words.REFUSED_NETWORK -> askAboutNetwork()
            Words.CODE, Words.UNSUPPORTED, Words.ADD, null -> screen.open(Page.CONNECTION)
        }
    }

    /** Back leads to the connections. */
    fun choosePc() {
        screen.open(Page.CONNECTION)
        screen.open(Page.PCS)
    }

    /** The answer leads back to the connections. */
    private fun askAboutNetwork() {
        screen.open(Page.CONNECTION)
        screen.open(Page.NETWORK)
    }

    /** The PC is waiting for the user to do this. */
    fun showNext(next: CableProtocol.Next) = when (next) {
        CableProtocol.Next.TETHERING -> if (!wifi.isTethered) openTethering() else Unit // The user may have been faster.
        CableProtocol.Next.MIDI -> screen.open(Page.HELP_MIDI)
        CableProtocol.Next.FILES -> screen.open(Page.HELP_FILES)
    }

    /** Android doesn't let apps turn it on by themselves. */
    fun openWifi() = screen.openSettings(Intent(Settings.ACTION_WIFI_SETTINGS), Settings.ACTION_SETTINGS)

    fun openTethering() = screen.openSettings(Intent(TETHER_SETTINGS), Settings.ACTION_WIRELESS_SETTINGS)

    private fun pick(mode: Mode) = connections.pickMode(mode)

    /** Picks a mode, and shows the user what it needs from them. */
    private fun choose(mode: Mode) {
        pick(mode)
        // If the PC is on the cable, it first asks there, then says when it's time for the next step here.
        val isPcAsking = usb.pcName != null
        when (mode) {
            Mode.MIDI -> if (!isPcAsking) showNext(CableProtocol.Next.MIDI)
            Mode.TETHERING -> if (!isPcAsking && !wifi.isTethered) openTethering()
            Mode.WIFI -> if (wifi.hasNetwork && wifi.isNetworkAllowed != true) askAboutNetwork() else if (wifi.target == null) screen.open(Page.PCS)
            Mode.BLUETOOTH, Mode.PLAIN -> when {
                !connections.hasPermission() -> screen.askForPermission { choose(mode) }
                gamepad.isOff -> screen.turnOnBluetooth()
                gamepad.lastPc == null -> screen.open(Page.PCS)
            }
            Mode.AUTOMATIC, Mode.WINUSB -> Unit
        }
    }

    private fun use(pc: PcList.Entry<WifiGamepad.Pc, BluetoothDevice>) {
        connections.use(pc)
        screen.back()
        if (modes.mode.isBluetooth && pc.bluetooth == null) pairNewPc()
        else if (modes.mode == Mode.WIFI && pc.wifi == null) say(text(R.string.open_there, pc.name))
    }

    fun pairNewPc() {
        if (!connections.hasPermission()) {
            screen.askForPermission(::pairNewPc)
            return
        }
        if (!modes.mode.isBluetooth) {
            modeBeforePairing = modes.mode
            pick(Mode.BLUETOOTH)
        }
        gamepad.waitForNewPc()
        screen.askToBeVisible(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180))
    }

    /** Whether the user let PCs find this phone, which pairing needs. */
    fun answeredVisible(result: Int) {
        val before = modeBeforePairing
        modeBeforePairing = null
        if (result != Activity.RESULT_CANCELED) screen.open(Page.HELP_PAIR) else if (before != null) pick(before)
    }

    /** How it's going, in full. */
    private fun statusText(): String {
        val text = when (connections.connection) {
            Connection.WIRED ->
                if (connections.isWired()) text(R.string.status_wired, usb.pcName, nameOf(if (usb.isMidi) Mode.MIDI else Mode.WINUSB))
                else if (modes.mode == Mode.AUTOMATIC) text(R.string.status_cable_waiting)
                else text(if (modes.mode == Mode.MIDI) R.string.status_midi_waiting else R.string.status_winusb_waiting)
            Connection.WIFI -> if (connections.isWaiting && connections.wifiStatus == WifiGamepad.Status.Connected) tetheringText() else wifiText()
            Connection.BLUETOOTH -> if (connections.hasPermission()) bluetoothText() else text(R.string.status_permission)
            null -> return text(R.string.state_not_connected)
        }
        val meanwhile = meanwhile()
        return if (meanwhile == null) text else text(R.string.status_meanwhile, nameOf(meanwhile), text)
    }

    /** What's used until the chosen connection works, or null. */
    private fun meanwhile() = connections.summary().meanwhile(isXInput = (connections.status as? Status.Connected)?.isXbox == true)

    private fun wifiText(): String {
        val pc = wifi.target?.name
        val now = connections.wifiStatus
        return when {
            now == WifiGamepad.Status.Connected ->
                if (wifi.isTethered) text(R.string.status_wired, pc, nameOf(Mode.TETHERING))
                else text(R.string.status_wifi_connected, pc)
            modes.mode != Mode.TETHERING && wifi.isOnNewNetwork -> textOf(Words.NEW_NETWORK)
            modes.mode != Mode.TETHERING && pc != null && wifi.isNetworkAllowed == false -> textOf(Words.REFUSED_NETWORK)
            now is WifiGamepad.Status.Pairing -> textOf(Words.CODE)
            now == WifiGamepad.Status.Unanswered -> text(R.string.status_wifi_unanswered, pc)
            now == WifiGamepad.Status.Unpaired -> text(R.string.status_wifi_unpaired, pc)
            modes.mode == Mode.TETHERING -> tetheringText()
            pc == null -> text(R.string.status_ready)
            modes.mode == Mode.AUTOMATIC -> text(R.string.status_automatic, pc)
            else -> text(R.string.status_wifi_searching, pc)
        }
    }

    private fun tetheringText() = text(if (wifi.isSharing) R.string.status_tethering_on else R.string.status_tethering_waiting)

    private fun bluetoothText() = when (val now = connections.status) {
        Status.BluetoothOff -> text(R.string.status_bluetooth_off)
        Status.Unsupported -> text(R.string.status_unsupported)
        Status.Blocked -> text(R.string.status_blocked)
        Status.Starting -> text(R.string.status_starting)
        Status.Ready -> text(R.string.status_bluetooth_ready)
        is Status.Unreachable -> text(R.string.status_unreachable, nameOf(now.name))
        is Status.Connecting -> text(R.string.status_connecting, nameOf(now.name))
        is Status.Connected -> text(
            when {
                now.isXbox -> R.string.status_connected
                modes.mode == Mode.PLAIN -> R.string.status_plain
                else -> R.string.status_no_pc_app
            },
            nameOf(now.name),
        )
    }

    fun nameOf(mode: Mode) = text(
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

    private fun nameOf(name: String?) = name ?: text(R.string.unknown_device)

    private fun text(id: Int, vararg with: Any?) = if (with.isEmpty()) context.getString(id) else context.getString(id, *with)

    private fun say(what: String) = Toast.makeText(context, what, Toast.LENGTH_LONG).show()

    private companion object {
        /** Makers known to list USB among the connected devices in the settings. Others show something else there. */
        val HAS_USB_PAGE = setOf("google", "sony")

        /** Not in the public API, but has never changed. */
        const val TETHER_SETTINGS = "android.settings.TETHER_SETTINGS"
    }
}
