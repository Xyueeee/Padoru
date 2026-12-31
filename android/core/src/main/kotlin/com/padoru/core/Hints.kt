package com.padoru.core

import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionStatus.Bluetooth
import com.padoru.core.ConnectionStatus.Wifi

/** What keeps Automatic from connecting, as far as this phone can tell. */
enum class Hint {
    /** None was chosen yet, or it was unpaired. */
    NO_PC,

    /** Padoru.exe wasn't found. Also stops Bluetooth, as that app switches a phone off in Windows once it left. */
    PC_APP,

    /** That app only answers on networks that the user allowed there. */
    SAME_NETWORK,

    /** The user didn't allow this one here. */
    REFUSED_NETWORK,

    /** This phone isn't on one. */
    NETWORK,
    BLUETOOTH_OFF,
    PERMISSION,

    /** Not paired over Wi-Fi, or not any more, although Padoru is open on the PC. */
    PAIR,

    /** The PC is seen, but something in between blocks the rest. */
    UNANSWERED,

    /** Bluetooth on the PC, which this phone can't see. */
    BLUETOOTH_PC,

    /** Plugged in, but the PC can't use it. */
    CABLE,
}

/** How long Bluetooth may take to connect. It often needs that much to start, and Windows refuses the first call after a break. */
private const val BLUETOOTH_MS = 10_000L

/** How long the cable may take, which needs no PC to be chosen. */
private const val CABLE_MS = 3_000L

/**
 * Everything that the user can do about it, the most likely first. Empty while something works, or while it may still connect by
 * itself. Only about what [ConnectionChooser] is trying, or could use instead.
 *
 * @param isPcAppMissing Whether there's no sign of Padoru on the PC that this phone is for.
 * @param hasNetwork Whether this phone is on a network that PCs can be on.
 * @param canUseWifi Whether the PC that Bluetooth is waiting for was seen there.
 * @param isUnanswered Whether the PC was seen over Wi-Fi, but doesn't answer.
 * @param waitedMs How long nothing has worked.
 */
fun hintsFor(status: ConnectionStatus, isPcAppMissing: Boolean, hasNetwork: Boolean, canUseWifi: Boolean, isUnanswered: Boolean, waitedMs: Long): List<Hint> {
    if (status.mode != Mode.AUTOMATIC || status.inUse != null || status.leave != null || status.wifi == Wifi.PAIRING) return emptyList()
    if (status.wifi == Wifi.NONE && !status.isBluetoothSetUp) {
        return if (waitedMs < CABLE_MS) emptyList() else listOfNotNull(Hint.NO_PC, Hint.NETWORK.takeIf { isPcAppMissing && !hasNetwork })
    }
    val isTryingBluetooth = status.chosen == Connection.BLUETOOTH && status.bluetooth == Bluetooth.FINE
    if (isTryingBluetooth && waitedMs < BLUETOOTH_MS) return emptyList()
    val words = lights(status).words
    val isBlocked = !isPcAppMissing && isUnanswered && status.wifi == Wifi.SEARCHING
    val mayNeedBluetooth = status.isBluetoothSetUp && (isPcAppMissing || isBlocked)
    return listOfNotNull(
        Hint.PC_APP.takeIf { isPcAppMissing },
        Hint.SAME_NETWORK.takeIf { isPcAppMissing && hasNetwork && status.wifi == Wifi.SEARCHING },
        Hint.REFUSED_NETWORK.takeIf { isPcAppMissing && hasNetwork && status.wifi == Wifi.REFUSED_NETWORK && words != Words.REFUSED_NETWORK },
        Hint.NETWORK.takeIf { isPcAppMissing && !hasNetwork && status.wifi != Wifi.NONE },
        Hint.UNANSWERED.takeIf { isBlocked },
        Hint.BLUETOOTH_OFF.takeIf { mayNeedBluetooth && status.bluetooth == Bluetooth.OFF && words != Words.BLUETOOTH_OFF },
        Hint.PERMISSION.takeIf { mayNeedBluetooth && status.bluetooth == Bluetooth.NO_PERMISSION && words != Words.PERMISSION },
        Hint.PAIR.takeIf { status.wifi == Wifi.UNPAIRED && !status.isComingBack && words != Words.UNPAIRED },
        Hint.PAIR.takeIf { !isPcAppMissing && canUseWifi && status.isBluetoothSetUp && status.wifi == Wifi.NONE },
        Hint.BLUETOOTH_PC.takeIf { !isPcAppMissing && isTryingBluetooth && status.wifi != Wifi.UNPAIRED },
        // While Bluetooth is tried, the cable is more likely there to charge.
        Hint.CABLE.takeIf { !isPcAppMissing && status.isOverdue && status.cable == null && status.chosen != Connection.BLUETOOTH },
    )
}

/**
 * What a tap can solve, as the user couldn't do that anywhere else while Automatic is on. Null if there's nothing like that.
 *
 * @param isInMenu Whether the other [hints] are shown next to it. Otherwise it's only for the likeliest one.
 */
fun fixFor(hints: List<Hint>, isInMenu: Boolean): Words? = when {
    !isInMenu && Hint.PC_APP in hints -> null
    Hint.PAIR in hints -> Words.UNPAIRED
    Hint.PERMISSION in hints -> Words.PERMISSION
    else -> null
}
