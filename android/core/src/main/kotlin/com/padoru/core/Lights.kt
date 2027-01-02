package com.padoru.core

import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionStatus.Bluetooth
import com.padoru.core.ConnectionStatus.Wifi

/** How one kind of connection is doing. */
enum class Light {
    /** Not set up, or switched off. */
    OFF,

    /** Set up, but not in use. */
    READY,

    /** The input goes there. */
    USE,

    /** Chosen, but it doesn't work yet. */
    BUSY,

    /** It only goes on once the user does something. [Lights.words] says what. */
    ASK,
}

/** What the user has to know or do. Everything else is only in the menu. */
enum class Words { CODE, REMOVED, FULL, REPLACED, PERMISSION, BLUETOOTH_OFF, BLOCKED, UNSUPPORTED, UNPAIRED, ADD, NEW_NETWORK, REFUSED_NETWORK }

/** @property cableKind How the cable is used or should be, or null if that's not known. */
data class Lights(val wifi: Light, val bluetooth: Light, val cable: Light, val cableKind: Mode? = null, val words: Words? = null)

/** All of them in one. */
enum class Signal {
    CONNECTED,

    /** One works, and another one is tried or needs the user. */
    CONNECTED_AND_MORE,
    CONNECTING,

    /** Also if it only goes on once the user does something. */
    NONE,
}

val Lights.signal: Signal get() {
    val all = listOf(cable, wifi, bluetooth)
    return when {
        Light.USE in all -> if (Light.BUSY in all || Light.ASK in all) Signal.CONNECTED_AND_MORE else Signal.CONNECTED
        Light.BUSY in all -> Signal.CONNECTING
        else -> Signal.NONE
    }
}

/**
 * Everything that [lights] go by.
 *
 * @property chosen The connection that should be used. Null while there's none, as after [leave].
 * @property isWorking Whether it is.
 * @property inUse Where the input goes. Can be another one than [chosen] until that works.
 * @property isOffNetwork Whether the phone is on no network that the PC can be on, such as with its Wi-Fi turned off.
 * @property isBluetoothSetUp Whether there's a PC that was used over Bluetooth before.
 * @property hasBluetoothPc Whether there's a PC to call over Bluetooth, also one that was only guessed.
 * @property cable How the PC can be reached through the cable now, or null if it can't.
 * @property isWaiting Whether a better connection was lost and is waited for, although another one works.
 * @property leave Why the PC sent this phone away, if it did, and [left] what it used until then.
 * @property isStillRemoved Whether the user wants to be back after the PC removed this phone, but the PC didn't answer for a while.
 * @property isComingBack Whether the user just asked to be back, and this phone still does what it takes by itself.
 * @property isOverdue Whether the cable is plugged in for longer than it usually takes to work.
 */
data class ConnectionStatus(
    val mode: Mode,
    val chosen: Connection?,
    val isWorking: Boolean = false,
    val inUse: Mode? = null,
    val wifi: Wifi = Wifi.NONE,
    val bluetooth: Bluetooth = Bluetooth.FINE,
    val isBluetoothSetUp: Boolean = false,
    val hasBluetoothPc: Boolean = true,
    val cable: Mode? = null,
    val isWaiting: Boolean = false,
    val leave: ModeSync.Leave? = null,
    val left: Mode? = null,
    val isStillRemoved: Boolean = false,
    val isOverdue: Boolean = false,
    val isComingBack: Boolean = false,
    val isOffNetwork: Boolean = false,
) {
    /**
     * [NONE] if no PC was picked. [UNPAIRED] if the PC doesn't know this phone any more. [NEW_NETWORK] if the PC is there,
     * but the user didn't say yet whether to use this network, and [REFUSED_NETWORK] if they said no.
     */
    enum class Wifi { NONE, SEARCHING, PAIRING, UNPAIRED, CONNECTED, NEW_NETWORK, REFUSED_NETWORK }

    /** What's wrong with it. [BLOCKED] if Android didn't let the controller start. */
    enum class Bluetooth { FINE, NO_PERMISSION, OFF, BLOCKED, UNSUPPORTED }
}

/**
 * What's used until the chosen connection works, or null if that's not worth saying.
 *
 * @param isXInput Whether Padoru on the PC takes the input over Bluetooth. Without it, the phone is a DirectInput controller.
 */
fun ConnectionStatus.meanwhile(isXInput: Boolean): Mode? = when {
    chosen == null || isWorking -> null
    inUse != Mode.BLUETOOTH -> inUse
    chosen == Connection.BLUETOOTH -> null // That's the same one, only without Padoru on the PC.
    else -> if (isXInput) Mode.BLUETOOTH else Mode.PLAIN
}

/**
 * Whether the chosen mode only works once the user turns off USB Tethering. Choosing MIDI in Android does that by itself.
 *
 * @param isSharing Whether it's on.
 */
fun isTetheringInTheWay(mode: Mode, inUse: Mode?, isSharing: Boolean) = isSharing && inUse != mode && (mode == Mode.WIFI || mode == Mode.WINUSB)

private enum class Kind { WIFI, BLUETOOTH, CABLE }

private fun kindOf(mode: Mode) = when (mode) {
    Mode.WINUSB, Mode.MIDI, Mode.TETHERING -> Kind.CABLE
    Mode.BLUETOOTH, Mode.PLAIN -> Kind.BLUETOOTH
    Mode.WIFI, Mode.AUTOMATIC -> Kind.WIFI
}

fun lights(status: ConnectionStatus): Lights {
    val shown = mutableMapOf(
        Kind.WIFI to if (status.wifi in setOf(Wifi.PAIRING, Wifi.CONNECTED) || status.wifi == Wifi.SEARCHING && !status.isOffNetwork) Light.READY else Light.OFF,
        Kind.BLUETOOTH to if (status.isBluetoothSetUp && status.bluetooth == Bluetooth.FINE) Light.READY else Light.OFF,
        Kind.CABLE to if (status.cable == null) Light.OFF else Light.READY,
    )
    var cableKind = status.cable
    var words: Words? = null
    status.inUse?.let {
        shown[kindOf(it)] = Light.USE
        if (kindOf(it) == Kind.CABLE) cableKind = it
    }

    // After what's in use, as a new way to use the same cable is what the user waits for.
    if (status.chosen != null && !status.isWorking) {
        val isForTethering = status.mode == Mode.TETHERING || status.isWaiting && status.chosen == Connection.WIFI && status.wifi == Wifi.CONNECTED
        val isOnlyBluetooth = status.mode == Mode.AUTOMATIC && (status.wifi == Wifi.NONE || status.wifi == Wifi.REFUSED_NETWORK) && status.cable == null && status.isBluetoothSetUp &&
            status.bluetooth != Bluetooth.FINE
        val waited = when {
            isForTethering || status.chosen == Connection.WIRED -> Kind.CABLE
            isOnlyBluetooth || status.chosen == Connection.BLUETOOTH -> Kind.BLUETOOTH
            else -> Kind.WIFI
        }
        // Also for the cable, as the PC leaves that alone if it doesn't know this phone. Over Wi-Fi it can get to know it again.
        val isKnownSoon = status.isComingBack || status.chosen == Connection.WIRED && !status.isOverdue
        val isPlaying = status.mode == Mode.AUTOMATIC && status.inUse != null // Only looking for something better.
        val onWifi = wordsOf(status.wifi).takeIf { it != Words.UNPAIRED || !isKnownSoon && !isPlaying }
        words = if (waited == Kind.BLUETOOTH) wordsOf(status.bluetooth) else onWifi ?: Words.ADD.takeIf { status.isStillRemoved && status.chosen == Connection.WIRED }
        // When automatic, nothing was chosen before there's a PC.
        val isNothing = status.mode == Mode.AUTOMATIC && waited == Kind.WIFI && status.wifi == Wifi.NONE
        if (!isNothing) shown[waited] = if (words == null) Light.BUSY else Light.ASK
        if (waited == Kind.CABLE) cableKind = if (isForTethering) Mode.TETHERING else status.mode.takeIf { it != Mode.AUTOMATIC }
    }

    if (status.wifi == Wifi.NEW_NETWORK || status.wifi == Wifi.REFUSED_NETWORK) {
        val onNetwork = networkWords(status)
        if (shown[Kind.WIFI] != Light.USE) shown[Kind.WIFI] = if (onNetwork == null) Light.OFF else Light.ASK
        words = onNetwork ?: words
    }

    if (status.leave != null && status.left != null) {
        shown[kindOf(status.left)] = Light.ASK
        if (kindOf(status.left) == Kind.CABLE) cableKind = status.left
        words = when (status.leave) {
            ModeSync.Leave.REMOVED -> Words.REMOVED
            ModeSync.Leave.FULL -> Words.FULL
            ModeSync.Leave.REPLACED -> Words.REPLACED
        }
    }
    return Lights(shown.getValue(Kind.WIFI), shown.getValue(Kind.BLUETOOTH), shown.getValue(Kind.CABLE), cableKind, words)
}

/** Only if Wi-Fi would be used, so not while the cable is. After a refusal, only if nothing else can work. */
private fun networkWords(status: ConnectionStatus): Words? {
    val isWanted = status.mode == Mode.WIFI || status.mode == Mode.AUTOMATIC && status.chosen != null && status.chosen != Connection.WIRED &&
        status.inUse?.let(::kindOf) != Kind.CABLE
    return when {
        !isWanted || status.leave != null -> null
        status.wifi == Wifi.NEW_NETWORK -> Words.NEW_NETWORK
        status.mode == Mode.WIFI || status.chosen == Connection.WIFI && status.inUse == null && !status.isBluetoothSetUp -> Words.REFUSED_NETWORK
        else -> null
    }
}

private fun wordsOf(wifi: Wifi) = when (wifi) {
    Wifi.PAIRING -> Words.CODE
    Wifi.UNPAIRED -> Words.UNPAIRED
    else -> null
}

private fun wordsOf(bluetooth: Bluetooth) = when (bluetooth) {
    Bluetooth.FINE -> null
    Bluetooth.NO_PERMISSION -> Words.PERMISSION
    Bluetooth.OFF -> Words.BLUETOOTH_OFF
    Bluetooth.BLOCKED -> Words.BLOCKED
    Bluetooth.UNSUPPORTED -> Words.UNSUPPORTED
}
