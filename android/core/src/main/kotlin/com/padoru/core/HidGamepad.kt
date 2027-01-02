package com.padoru.core

import kotlin.math.roundToInt

/**
 * The gamepad as Windows sees it over Bluetooth. [descriptor] and [encode] must agree bit for bit.
 *
 * It also has a private channel for Padoru.exe, which Windows and games ignore. While that app runs, input goes only
 * there, or games would get everything twice: from this gamepad and from the app's virtual Xbox controller.
 *
 * Axes follow the common generic pad convention: X/Y left stick, Z/Rz right stick, Rx/Ry triggers.
 */
object HidGamepad {
    const val REPORT_ID = 1

    /**
     * Carries the same report as [REPORT_ID], but only for Padoru.exe. In the other direction, the app sends one byte:
     * 1, repeatedly, to ask for input here, 0 when it closes, a new mode or a question. See [ModeSync].
     */
    const val PC_APP_REPORT_ID = 2

    val descriptor: ByteArray = bytes(
        0x05, 0x01, // Usage Page (Generic Desktop)
        0x09, 0x05, // Usage (Gamepad)
        0xA1, 0x01, // Collection (Application)
        0x85, REPORT_ID,

        // 16 buttons, 1 bit each
        0x05, 0x09, // Usage Page (Button)
        0x19, 0x01, 0x29, 0x10, // Usage 1..16
        0x15, 0x00, 0x25, 0x01, // Logical 0..1
        0x75, 0x01, 0x95, 0x10, // 16 x 1 bit
        0x81, 0x02, // Input (Data, Variable, Absolute)

        // Hat switch: 0..7 clockwise from up, anything else is released
        0x05, 0x01, // Usage Page (Generic Desktop)
        0x09, 0x39, // Usage (Hat switch)
        0x15, 0x00, 0x25, 0x07, // Logical 0..7
        0x35, 0x00, 0x46, 0x3B, 0x01, // Physical 0..315
        0x65, 0x14, // Unit (degrees)
        0x75, 0x04, 0x95, 0x01, // 1 x 4 bits
        0x81, 0x42, // Input (Data, Variable, Absolute, Null state)
        0x45, 0x00, 0x65, 0x00, // Reset physical range and unit
        0x81, 0x03, // 4 bits of padding

        // Sticks
        0x09, 0x30, 0x09, 0x31, 0x09, 0x32, 0x09, 0x35, // X, Y, Z, Rz
        0x16, 0x01, 0x80, 0x26, 0xFF, 0x7F, // Logical -32767..32767
        0x75, 0x10, 0x95, 0x04, // 4 x 16 bits
        0x81, 0x02,

        // Triggers
        0x09, 0x33, 0x09, 0x34, // Rx, Ry
        0x15, 0x00, 0x26, 0xFF, 0x00, // Logical 0..255
        0x75, 0x08, 0x95, 0x02, // 2 x 8 bits
        0x81, 0x02,
        0xC0, // End Collection

        // The private channel
        0x06, 0x00, 0xFF, // Usage Page (Vendor defined)
        0x09, 0x01, // Usage (1)
        0xA1, 0x01, // Collection (Application)
        0x85, PC_APP_REPORT_ID,
        0x15, 0x00, 0x26, 0xFF, 0x00, // Logical 0..255
        0x75, 0x08, // Bytes
        0x09, 0x02, 0x95, 0x0D, 0x81, 0x02, // 13 from the phone
        0x09, 0x03, 0x95, 0x01, 0x91, 0x02, // 1 to the phone
        0xC0, // End Collection
    )

    fun encode(state: GamepadState): ByteArray {
        val buttons = state.buttons.fold(0) { bits, button -> bits or (1 shl button.ordinal) }
        val lx = axis(state.leftX)
        val ly = axis(state.leftY)
        val rx = axis(state.rightX)
        val ry = axis(state.rightY)
        return bytes(
            buttons, buttons shr 8,
            state.dpad.ordinal,
            lx, lx shr 8, ly, ly shr 8,
            rx, rx shr 8, ry, ry shr 8,
            trigger(state.leftTrigger), trigger(state.rightTrigger),
        )
    }

    /**
     * For [PC_APP_REPORT_ID]. Also says the mode, in the bits that no button uses, which older versions of the app ignore. The
     * last one says that this phone can answer [ModeSync.BLUETOOTH_WHO], as older ones must not be asked.
     *
     * @param mayLeave Asks the app to say nothing until a report without this, as Windows would call a phone that left back to
     * deliver it. It's in the bits next to the hat, which older versions ignore too.
     */
    fun encodeForPcApp(state: GamepadState, mode: Mode, isNew: Boolean, mayLeave: Boolean = false): ByteArray = encode(state).also {
        if (mayLeave) it[2] = (it[2].toInt() or LEAVES).toByte()
        it[1] = (it[1].toInt() or ((mode.ordinal + 1) shl 3) or (if (isNew) 0x40 else 0) or KNOWS_ITSELF).toByte()
    }

    /**
     * The answer to [ModeSync.BLUETOOTH_WHO], also for [PC_APP_REPORT_ID]. It has no mode, which tells it from input.
     * @param phoneId The one that the other connections use, in hex.
     * @param kind See [ModeSync.kind].
     * @param times See [PressTimes.said]. Older versions of the PC app ignore it.
     */
    fun identity(phoneId: String, kind: Byte, times: ByteArray): ByteArray {
        val id = phoneId.chunked(2).map { it.toInt(16) }
        return bytes(times[0].toInt(), KNOWS_ITSELF, *id.toIntArray(), id.fold(0x5a) { sum, byte -> sum xor byte }, kind.toInt(), times[1].toInt())
    }

    private const val KNOWS_ITSELF = 0x80
    private const val LEAVES = 0x10

    private fun axis(value: Float) = (value.coerceIn(-1f, 1f) * 32767).roundToInt()
    private fun trigger(value: Float) = (value.coerceIn(0f, 1f) * 255).roundToInt()
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
