package com.padoru.core

/**
 * What the phone and Padoru.exe say to each other over the USB cable, in accessory or MIDI mode. Must match the PC
 * app's UsbPhones.cs and MidiPhones.cs.
 *
 * The PC repeats the announcement it also uses on the network, so the phone knows it's there. The phone answers with the
 * report it also uses over Bluetooth. There's no pairing, because the user plugs in the cable and allows it on the phone.
 *
 * Both sides also say how the user wants to connect. See [ModeSync]. The phone adds the id it has on the network, so the PC
 * can tell a phone that moves to the cable from another one. It says that now and then until it hears the PC. If the PC
 * gets that but still can't reach the phone, it restarts accessory mode, because some phones stop receiving after the app
 * was closed and opened again.
 *
 * The PC also says which player this phone is. See [Feedback]. Versions before 1.4 ignore that.
 *
 * For its latency test, the PC asks a question, and the phone answers at once with the same number and [PressTimes].
 *
 * For a backup, the phone says what's coming, and the PC that it's ready. Then it comes in pieces, and the answer comes back the same
 * way. Presses go on meanwhile. See [Parts]. Versions before 1.6 never say that they're ready.
 *
 * Before the PC lets go of the cable for good, it says what the user wants to use it for next. Only the user can choose that
 * on the phone, but the app can open the right place.
 *
 * Some phones can't end an app that waits for a silent PC, and then can't open it again until the cable is replugged. So the
 * phone only listens while the PC does: the PC says when it lets go, and [PING] shows when it's back.
 */
object CableProtocol {
    /** The PC is gone after this long without an announcement. It sends them every 300 ms. */
    const val LOST_MS = 1_000L

    /** In the order of the PC app's numbers. */
    enum class Next { FILES, MIDI, TETHERING }

    private val NEXT = header(8)
    private val MODE = header(9)
    private val LEAVING = header(10)

    /** Means nothing, as it can wait on the cable for a long time. */
    val PING = header(11)

    private val FEEDBACK = header(12)
    private val QUESTION = header(13)
    private val ANSWER = header(14)
    private val START = header(15)
    private val READY = header(16)
    private val PART = header(17)

    /** Android holds up to 4 messages that the PC hasn't read, so once this many are sent, it's reading. */
    const val PINGS = 5

    /** Whether the PC stops using the cable, and won't say anything else until it's back. */
    fun isLeaving(buffer: ByteArray, length: Int): Boolean = body(LEAVING, 0, buffer, length) != null

    /** What to use the cable for next, or null if this doesn't say that. */
    fun next(buffer: ByteArray, length: Int): Next? =
        body(NEXT, 1, buffer, length)?.let { Next.entries.getOrNull(it[0].toInt()) }

    /** The PC's mode, or null if this doesn't say that. */
    fun mode(buffer: ByteArray, length: Int): ModeSync.State? = body(MODE, ModeSync.SIZE, buffer, length)?.let(ModeSync::decode)

    /** Tells the PC the phone's, from [ModeSync.encode]. */
    fun mode(state: ByteArray, phoneId: String): ByteArray = MODE + state + phoneId.hexToBytes()

    /** What the PC says about this phone's virtual controller, or null if this doesn't say that. */
    fun feedback(buffer: ByteArray, length: Int): Feedback? = body(FEEDBACK, Feedback.SIZE, buffer, length)?.let(Feedback::decode)

    /** The number of the PC's question, or null if this doesn't say that. */
    fun question(buffer: ByteArray, length: Int): Byte? = body(QUESTION, 1, buffer, length)?.single()

    /** @param times See [PressTimes.said]. */
    fun answer(number: Byte, times: ByteArray): ByteArray = ANSWER + number + times

    /** From [Parts.start]. */
    fun start(what: ByteArray): ByteArray = START + what

    fun start(buffer: ByteArray, length: Int): ByteArray? = body(START, Parts.START_SIZE, buffer, length)

    fun isReady(buffer: ByteArray, length: Int): Boolean = body(READY, 0, buffer, length) != null

    /** From [Parts.part]. */
    fun part(what: ByteArray): ByteArray = PART + what

    fun part(buffer: ByteArray, length: Int): ByteArray? = if (length > PART.size) body(PART, length - PART.size, buffer, length) else null

    private fun header(type: Int) = byteArrayOf('P'.code.toByte(), 'a'.code.toByte(), 'd'.code.toByte(), 1, type.toByte())

    private fun body(header: ByteArray, size: Int, buffer: ByteArray, length: Int): ByteArray? =
        if (length == header.size + size && header.indices.all { buffer[it] == header[it] }) buffer.copyOfRange(header.size, length)
        else null

    /** Whether this is Padoru.exe, and not a car or another accessory. Must match usb_accessory.xml too. */
    fun isPc(manufacturer: String?, model: String?) = manufacturer == "Padoru" && model == "Padoru PC"

    fun input(state: GamepadState): ByteArray = byteArrayOf(HidGamepad.REPORT_ID.toByte()) + HidGamepad.encode(state)

    /** Which PC this is, or null if this isn't its announcement. */
    fun pc(buffer: ByteArray, length: Int): WifiProtocol.Message.Beacon? =
        WifiProtocol.read(buffer, length) as? WifiProtocol.Message.Beacon
}
