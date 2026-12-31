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

    /**
     * Whether to leave a working connection for a better one, and a lost one for a worse one. Only for [Mode.AUTOMATIC], and only
     * the PC can change it.
     */
    data class Moves(val up: Boolean, val down: Boolean)

    @Volatile
    var moves = Moves(up = true, down = true)

    /** Called with every change of [moves], on any thread. */
    @Volatile
    var saveMoves: ((Moves) -> Unit)? = null

    fun hear(theirs: Moves) {
        if (theirs == moves) return
        moves = theirs
        saveMoves?.invoke(theirs)
    }

    /** The user chose this here. */
    @Synchronized
    fun pick(mode: Mode) = set(mode, true)

    fun hear(theirs: State) {
        if (ComingBack.isTakenBack(theirs)) takenBack()
        theirs.moves?.let(::hear)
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

    /** Whether this is a tablet, only for the PC's icon. Asked each time, as it changes when some phones unfold. */
    @Volatile
    var isTablet: () -> Boolean = { false }

    /** For [encode] and [HidGamepad.identity]. Older versions say 0 there, and ignore it. */
    val kind: Byte get() = ((if (isTablet()) 1 else 2) + (if (wantsBack) WANTS_BACK else 0) + HEARS_FEEDBACK).toByte()

    /** The user asked here to connect again after the PC removed this phone, and the PC didn't take it back yet. */
    @Volatile
    var wantsBack = false

    /** What was used when the PC removed this phone, or null if it didn't. Also counts after a restart, as the PC may not say it again. */
    @Volatile
    var removedFrom: Mode? = null
        set(value) {
            if (field == value) return
            field = value
            saveRemoved?.invoke(value)
        }

    /** Called with every change of [removedFrom], on any thread. */
    @Volatile
    var saveRemoved: ((Mode?) -> Unit)? = null

    /** The PC uses this phone, so it isn't removed, or not any more. */
    fun takenBack() {
        wantsBack = false
        removedFrom = null
    }

    /** Why this phone has to leave. */
    enum class Leave { REPLACED, FULL, REMOVED }

    /** What the other side has to know. The PC puts something else in the last byte. */
    @Synchronized
    fun encode(): ByteArray = byteArrayOf(mode.ordinal.toByte(), if (isNew) 1 else 0, kind)

    private fun set(mode: Mode, isNew: Boolean) {
        this.mode = mode
        this.isNew = isNew
        save(mode, isNew)
    }

    /**
     * @property isCableAllowed Whether the PC's wired type is tethering. Otherwise it doesn't take input from there.
     * @property isReplaced Whether this phone has to leave. Before v1.3, that's because the PC uses another one now.
     * @property isFull Whether that's because Windows has as many controllers as it allows.
     * @property isRemoved Whether that's because the user removed this phone on the PC.
     * @property moves Null if it doesn't say that now.
     */
    data class State(val mode: Mode, val isNew: Boolean, val isCableAllowed: Boolean, val isReplaced: Boolean = false, val isFull: Boolean = false,
        val moves: Moves? = null, val isRemoved: Boolean = false) {
        val leave get() = if (!isReplaced) null else if (isRemoved) Leave.REMOVED else if (isFull) Leave.FULL else Leave.REPLACED
    }

    companion object {
        const val SIZE = 3
        private const val TETHERING_TYPE = 2
        private const val REPLACED = 3
        private const val FULL = 2 // Where it says whether the mode is new. Older versions take it for no.
        private const val REMOVED = 4 // In the same place.
        private const val WANTS_BACK = 0x10

        /** This version understands [Feedback] over Bluetooth. Older ones take it for the PC app leaving, so they mustn't get it. */
        private const val HEARS_FEEDBACK = 0x20
        private const val TELL_BASE = 0x10

        /** Over Bluetooth, the PC says this instead of [State.isReplaced]. */
        const val BLUETOOTH_REPLACED: Byte = 0x20

        /** The same, but [State.isFull]. */
        const val BLUETOOTH_FULL: Byte = 0x21

        /** The same, but [State.isRemoved]. */
        const val BLUETOOTH_REMOVED: Byte = 0x22

        /** The PC asks which phone this is. See [HidGamepad.identity]. */
        const val BLUETOOTH_WHO: Byte = 0x30

        /** What the PC says in a [State] where it otherwise says that the mode is new, or over Bluetooth to say that it's there. */
        private const val NOT_UP = 1
        private const val NOT_DOWN = 2
        private const val CLAIM_BASE = 0x40

        private fun moves(limits: Int) = Moves(up = limits and NOT_UP == 0, down = limits and NOT_DOWN == 0)

        /** Null if the PC said something else over Bluetooth. This also says that it's there. */
        fun movesOf(byte: Byte): Moves? = (byte - CLAIM_BASE).takeIf { it in 0..(NOT_UP or NOT_DOWN) }?.let(::moves)

        /** What the PC said over Bluetooth, where it has room for one byte and only says new modes. Null if it's no mode. */
        fun decode(byte: Byte): State? = Mode.entries.getOrNull(byte - TELL_BASE)?.let { State(it, isNew = true, isCableAllowed = false) }

        /** Null if it isn't valid, for example from a newer version. */
        fun decode(bytes: ByteArray): State? {
            if (bytes.size != SIZE) return null
            return State(Mode.entries.getOrNull(bytes[0].toInt()) ?: return null, bytes[1].toInt() == 1, bytes[2].toInt() == TETHERING_TYPE,
                bytes[2].toInt() == REPLACED, bytes[2].toInt() == REPLACED && bytes[1].toInt() == FULL,
                if (bytes[2].toInt() == REPLACED || bytes[1].toInt() == 1) null else moves(bytes[1].toInt() shr 4),
                bytes[2].toInt() == REPLACED && bytes[1].toInt() == REMOVED)
        }
    }
}
