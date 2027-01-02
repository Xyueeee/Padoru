package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import com.padoru.controller.BluetoothGamepad.Status
import com.padoru.controller.GuidePicture.Scene
import com.padoru.core.ConnectionStatus
import com.padoru.core.FirstStart
import com.padoru.core.FirstStart.Step
import com.padoru.core.Mode
import com.padoru.core.PcList

/**
 * What the guide of the first start says, and what its buttons do. Which step comes next is up to [FirstStart].
 *
 * @param saved What [toString] said before Android started the screen again.
 * @param before The mode when the user opened it again from Help, or null for the first start.
 * @param onChange Something was tapped, so it has to be shown again.
 */
@SuppressLint("MissingPermission") // The paired PCs are only read while Bluetooth is allowed.
class StartGuide(
    private val context: Context,
    app: PadoruApp,
    private val connections: Connections,
    private val page: ConnectionPage,
    saved: String?,
    before: Mode? = null,
    private val onChange: () -> Unit,
) {
    private val gamepad = app.gamepad
    private val wifi = app.wifi
    private val usb = app.usb
    private val modes = app.modes

    // Closed while it showed the code, so it goes on there.
    private val steps = FirstStart(saved ?: wifi.target?.takeIf { before == null }?.let { "FIND,HOW,WIFI|${it.id}" }.orEmpty(), before)

    /** The mode that was asked for last. The user can choose another one on the PC meanwhile, which stays. */
    private var mode: Mode? = null

    private val isOver get() = steps.isOver
    val isAgain get() = steps.isAgain
    val canGoBack get() = steps.number > 1 || isAgain

    /** Whether the user left it before anything was connected. */
    var wasLeft = false
        private set

    /** Call this all the time. Returns null once it's over. */
    fun show(): GuidePage? {
        val summary = connections.summary()
        steps.update(pcs().map { it.id }, usb.isPlugged, if (isAgain) works() else summary.isWorking || summary.inUse != null, now())
        if (!isOver) follow()
        return when (steps.step) {
            null -> null
            Step.FIND -> find()
            Step.HOW -> how(summary)
            Step.WIFI -> wifi()
            Step.CABLE -> cable()
            Step.OTHER -> other()
            Step.MIDI -> midi()
            Step.BLUETOOTH -> bluetooth(summary)
        }
    }

    /** Whether the way of this step works. */
    private fun works() = when (steps.step) {
        Step.WIFI -> connections.wifiStatus == WifiGamepad.Status.Connected && wifi.target?.id == steps.pc && (steps.mode != Mode.TETHERING || wifi.isTethered)
        Step.CABLE -> usb.pcName != null && !usb.isMidi
        Step.MIDI -> usb.pcName != null && usb.isMidi
        Step.BLUETOOTH -> connections.status is Status.Connected
        else -> false
    }

    fun back() {
        if (!steps.back() && isAgain) skip() else onChange()
    }

    fun skip() {
        wasLeft = true
        steps.skip()
        follow()
        onChange()
    }

    override fun toString() = steps.toString()

    /** Over the cable, they only count once that way is there. */
    private fun pcs() = if (steps.mode == Mode.TETHERING && !wifi.isSharing) emptyList() else wifi.nearby

    private fun follow() {
        if (steps.mode == mode) return
        mode = steps.mode
        if (modes.mode != steps.mode) connections.pickMode(steps.mode)
    }

    private fun open(step: Step) {
        steps.open(step)
        onChange()
    }

    private fun find(): GuidePage {
        val pcs = pcs()
        val isFirst = steps.number == 1
        if (steps.mode == Mode.TETHERING && !wifi.isSharing) {
            return page(R.string.guide_tethering, R.string.guide_tethering_text, Scene.TETHERING, R.string.mode_tethering, action = R.string.open_settings, onAction = page::openTethering)
        }
        val rows = pcs.map { pc ->
            Row(pc.id, pc.name.ifEmpty { text(R.string.unknown_device) }, isName = true, icon = R.drawable.ic_pc, iconColor = R.color.text, end = End.ARROW).onTap {
                steps.pick(pc.id)
                pair()
                onChange()
            }
        }
        val hasNetwork = wifi.hasNetwork || wifi.isSharing
        val others = if (!isFirst) emptyList() else listOfNotNull(
            if (hasNetwork) null else Row("wifi", text(R.string.guide_join), icon = R.drawable.ic_wifi, iconColor = R.color.text, end = End.ARROW).onTap(page::openWifi),
            Row("cable", text(R.string.guide_use_cable), icon = R.drawable.ic_cable, iconColor = R.color.text, end = End.ARROW).onTap { open(Step.CABLE) },
            Row("bluetooth", text(R.string.guide_no_app), icon = R.drawable.ic_bluetooth, iconColor = R.color.text, end = End.ARROW).onTap(::pairOverBluetooth),
        )
        val help = when {
            pcs.isNotEmpty() -> R.string.guide_found
            !hasNetwork -> R.string.guide_no_network
            steps.isLate(now()) -> R.string.guide_late
            else -> R.string.guide_find_text
        }
        return page(R.string.guide_find, help, Scene.OPEN, if (isFirst) R.string.guide_title else R.string.mode_wifi, rows = rows + others)
    }

    /** The same ways as on the PC. What works right now has a bright icon, as the lights do. */
    private fun how(summary: ConnectionStatus): GuidePage {
        val isPossible = summary.bluetooth != ConnectionStatus.Bluetooth.UNSUPPORTED
        fun way(key: String, title: Int, about: Int, icon: Int, isReady: Boolean, isPossible: Boolean = true, onTap: () -> Unit): Row {
            val row = Row(key, text(title), text(about), icon, iconColor = if (isReady) R.color.text else R.color.light_off, end = if (isPossible) End.ARROW else End.NONE, isDim = !isPossible)
            return if (isPossible) row.onTap(onTap) else row
        }
        return page(
            R.string.guide_how, R.string.guide_how_text, null, R.string.guide_title,
            rows = listOf(
                way("wifi", R.string.mode_wifi, R.string.guide_wifi_about, R.drawable.ic_wifi, wifi.nearby.isNotEmpty()) {
                    steps.useWifi(pcs().map { it.id })
                    pair()
                    onChange()
                },
                way("cable", R.string.cable, R.string.guide_cable_about, R.drawable.ic_cable, usb.isPlugged == true) { open(Step.CABLE) },
                way(
                    "bluetooth", R.string.bluetooth, if (isPossible) R.string.guide_bluetooth_about else R.string.state_unsupported, R.drawable.ic_bluetooth,
                    isPossible && !gamepad.isOff, isPossible, ::pairOverBluetooth,
                ),
            ),
        )
    }

    private fun wifi(): GuidePage {
        if (wifi.target?.id != steps.pc) pair() // It went on by itself.
        val name = wifi.target?.name.orEmpty().ifEmpty { text(R.string.unknown_device) }
        val title = if (steps.mode == Mode.TETHERING) R.string.mode_tethering else R.string.mode_wifi
        val now = connections.wifiStatus
        return when {
            now is WifiGamepad.Status.Pairing ->
                page(R.string.guide_code, R.string.guide_code_text, Scene.CODE, title, note = text(R.string.guide_waiting), code = now.code.chunked(3).joinToString(" "))
            now == WifiGamepad.Status.Unpaired -> page(R.string.guide_not_paired, R.string.guide_not_paired_text, Scene.OPEN, title, action = R.string.try_again, onAction = connections::pairAgain)
            else -> GuidePage(
                Step.WIFI, steps.number, text(title), text(R.string.status_connecting, name),
                when {
                    now == WifiGamepad.Status.Unanswered -> text(R.string.status_wifi_unanswered, name)
                    !wifi.hasNetwork && !wifi.isSharing -> text(R.string.guide_no_network)
                    else -> text(R.string.guide_wifi_text)
                },
                Scene.OPEN, isAgain = isAgain,
            )
        }
    }

    private fun cable(): GuidePage {
        val ways = listOf(Row("other", text(R.string.guide_other), end = End.ARROW).onTap { open(Step.OTHER) })
        return if (usb.isPlugged != true) page(R.string.guide_plug, R.string.guide_plug_text, Scene.PLUG, R.string.cable_winusb, rows = ways)
        else page(R.string.guide_winusb, R.string.guide_winusb_text, Scene.SET_UP, R.string.cable_winusb, rows = ways, note = text(R.string.guide_waiting))
    }

    private fun other() = page(
        R.string.guide_other_how, R.string.guide_other_text, null, R.string.cable,
        rows = listOf(
            Row(Mode.MIDI, text(R.string.mode_midi), text(R.string.midi_help), R.drawable.ic_midi, iconColor = R.color.text, end = End.ARROW).onTap { open(Step.MIDI) },
            Row(Mode.TETHERING, text(R.string.mode_tethering), text(R.string.tethering_help), R.drawable.ic_tethering, iconColor = R.color.text, end = End.ARROW).onTap {
                steps.useTethering()
                onChange()
            },
        ),
    )

    private fun midi(): GuidePage {
        val hasPage = page.hasUsbPage
        return GuidePage(
            Step.MIDI, steps.number, text(R.string.cable_with_mode, text(R.string.mode_midi)), text(R.string.guide_midi),
            text(R.string.next_midi) + "\n\n" + text(if (hasPage) R.string.usb_in_settings else R.string.usb_in_notifications),
            Scene.MIDI, note = text(R.string.guide_waiting), action = if (hasPage) text(R.string.open_settings) else null, isAgain = isAgain,
        ).apply { onAction = page::openUsbPage }
    }

    private fun bluetooth(summary: ConnectionStatus): GuidePage {
        val now = connections.status
        return when (summary.bluetooth) {
            ConnectionStatus.Bluetooth.NO_PERMISSION ->
                page(R.string.fix_permission, R.string.guide_permission_text, Scene.BLUETOOTH, R.string.bluetooth, action = R.string.allow, onAction = page::pairNewPc)
            ConnectionStatus.Bluetooth.OFF ->
                page(R.string.fix_bluetooth_off, R.string.guide_bluetooth_off_text, Scene.BLUETOOTH, R.string.bluetooth, action = R.string.turn_on, onAction = page::pairNewPc)
            ConnectionStatus.Bluetooth.UNSUPPORTED -> page(R.string.words_unsupported, R.string.guide_unsupported_text, Scene.BLUETOOTH, R.string.bluetooth)
            ConnectionStatus.Bluetooth.BLOCKED ->
                page(R.string.state_blocked, R.string.guide_blocked_text, Scene.BLUETOOTH, R.string.bluetooth, action = R.string.try_again, onAction = gamepad::start)
            ConnectionStatus.Bluetooth.FINE -> page(
                R.string.guide_add, R.string.guide_add_text, Scene.ADD, R.string.bluetooth,
                note = when (now) {
                    is Status.Connecting -> text(R.string.status_connecting, now.name ?: text(R.string.unknown_device))
                    is Status.Unreachable -> text(R.string.status_unreachable, now.name ?: text(R.string.unknown_device))
                    Status.Starting -> text(R.string.status_starting)
                    else -> text(R.string.guide_waiting)
                },
                // They were paired with this phone before the app was installed.
                rows = gamepad.pairedComputers.map { pc ->
                    Row(pc.address, pc.name ?: text(R.string.unknown_device), text(R.string.guide_paired), R.drawable.ic_pc, iconColor = R.color.text, end = End.ARROW, isName = true)
                        .onTap { connections.useOverBluetooth(pc) }
                },
                action = R.string.guide_visible, onAction = page::pairNewPc,
            )
        }
    }

    private fun pairOverBluetooth() {
        steps.open(Step.BLUETOOTH)
        follow() // First, as pairing depends on it.
        if (connections.status !is Status.Connected) page.pairNewPc()
        onChange()
    }

    /** With the PC that was found or picked. Also allows Wi-Fi on this network, as that's what choosing it means. */
    private fun pair() {
        if (steps.step != Step.WIFI) return
        val pc = wifi.nearby.find { it.id == steps.pc } ?: return
        if (wifi.target?.id == pc.id && connections.wifiStatus == WifiGamepad.Status.Connected) return
        // The same PC over Bluetooth stays set up.
        val same = if (connections.hasPermission() && !gamepad.isOff) gamepad.pairedComputers.singleOrNull { PcList.isSame(pc.name, it.name.orEmpty()) } else null
        connections.use(PcList.Entry(pc.name, pc, same))
    }

    private fun page(
        heading: Int, what: Int, scene: Scene?, title: Int, code: String = "", note: String = "", rows: List<Row> = emptyList(), action: Int? = null, onAction: () -> Unit = {},
    ) = GuidePage(steps.step ?: heading, steps.number, text(title), text(heading), text(what), scene, code, note, rows, action?.let { text(it) }, isAgain).apply { this.onAction = onAction }

    private fun text(id: Int, vararg with: Any?) = if (with.isEmpty()) context.getString(id) else context.getString(id, *with)

    private fun now() = SystemClock.uptimeMillis()
}
