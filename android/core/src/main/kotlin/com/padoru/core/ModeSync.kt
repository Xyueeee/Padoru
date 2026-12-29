package com.padoru.core

/**
 * How the user wants to connect. The numbers are sent and saved, so don't change the order. Must match the PC app's
 * ModeSync.cs.
 */
enum class Mode {
    /** Wired if it's plugged in, else Wi-Fi, else Bluetooth. */
    AUTOMATIC,
    WINUSB, MIDI, TETHERING,
    WIFI,

    /** Through Padoru.exe, so games see an Xbox controller. */
    BLUETOOTH,

    /** Just the phone's own Bluetooth gamepad, which Padoru.exe leaves alone. */
    PLAIN;

    val isBluetooth get() = this == BLUETOOTH || this == PLAIN
}

/**
 * Keeps the [mode] the same on the phone and the PC, although it can be changed on both, also while they're apart.
 *
 * Each side says its mode and whether that's new, so chosen there and not known to the other yet. A new choice beats an old
 * one. If both are new, the phone's counts, as that's what the user holds. This is the phone's half.
 */
class ModeSync(mode: Mode, isNew: Boolean, private val save: (Mode, Boolean) -> Unit) {
    @Volatile
    var mode = mode
        private set

    @Volatile
    var isNew = isNew
        private set

    /** Called after the PC changed the mode, on any thread. */
    @Volatile
    var onAdopted: (() -> Unit)? = null

    /** The user chose this here. */
    @Synchronized
    fun pick(mode: Mode) = set(mode, true)

    fun hear(theirs: State) {
        val isAdopted = synchronized(this) {
            when {
                theirs.mode == mode -> {
                    if (isNew) set(mode, false)
                    false
                }
                theirs.isNew && !isNew -> {
                    set(theirs.mode, false)
                    true
                }
                else -> false // The PC takes over this one.
            }
        }
        if (isAdopted) onAdopted?.invoke()
    }

    /** What the other side has to know. The last byte is only for the PC to fill. */
    @Synchronized
    fun encode(): ByteArray = byteArrayOf(mode.ordinal.toByte(), if (isNew) 1 else 0, 0)

    private fun set(mode: Mode, isNew: Boolean) {
        this.mode = mode
        this.isNew = isNew
        save(mode, isNew)
    }

    /**
     * @property isCableAllowed Whether the PC's wired type is tethering. Otherwise it doesn't take input from there.
     * @property isReplaced Whether the PC uses another phone now, which connected later.
     */
    data class State(val mode: Mode, val isNew: Boolean, val isCableAllowed: Boolean, val isReplaced: Boolean = false)

    companion object {
        const val SIZE = 3
        private const val TETHERING_TYPE = 2
        private const val REPLACED = 3
        private const val TELL_BASE = 0x10

        /** Over Bluetooth, the PC says this instead of [State.isReplaced]. */
        const val BLUETOOTH_REPLACED: Byte = 0x20

        /** What the PC said over Bluetooth, where it has room for one byte and only says new modes. Null if it's no mode. */
        fun decode(byte: Byte): State? = Mode.entries.getOrNull(byte - TELL_BASE)?.let { State(it, isNew = true, isCableAllowed = false) }

        /** Null if it isn't valid, for example from a newer version. */
        fun decode(bytes: ByteArray): State? {
            if (bytes.size != SIZE) return null
            return State(Mode.entries.getOrNull(bytes[0].toInt()) ?: return null, bytes[1].toInt() == 1, bytes[2].toInt() == TETHERING_TYPE, bytes[2].toInt() == REPLACED)
        }
    }
}
