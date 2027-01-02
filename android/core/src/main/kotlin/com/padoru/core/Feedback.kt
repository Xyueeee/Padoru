package com.padoru.core

/**
 * What the PC says about this phone's virtual controller. Must match the PC app's Feedback.cs.
 *
 * @property player The number that games know it by, from 1 to [MAX_PLAYER]. 0 if it has none.
 * @property large How strongly the game wants the large motor to run, from 0 to 255.
 * @property small The same for the small one.
 * @property lacksAdmin Whether Padoru.exe has no administrator rights, which WinUSB needs.
 */
data class Feedback(val player: Int, val large: Int, val small: Int, val lacksAdmin: Boolean = false) {
    companion object {
        const val SIZE = 3
        const val MAX_PLAYER = 4
        val NONE = Feedback(0, 0, 0)

        /** Next to the player number. */
        private const val LACKS_ADMIN = 0x80

        // Bluetooth has room for one byte only, and no place for both motors.
        private const val PLAYER_BASE = 0x50
        private const val LACKS_ADMIN_BASE = 0x58
        private const val MOTOR_BASE = 0x80

        /** Null if it isn't valid, for example from a newer version. */
        fun decode(bytes: ByteArray): Feedback? {
            if (bytes.size != SIZE) return null
            val (first, large, small) = bytes.map { it.toInt() and 0xff }
            val player = first and LACKS_ADMIN.inv()
            return if (player > MAX_PLAYER) null else Feedback(player, large, small, lacksAdmin = first != player)
        }

        /** Whether this is about the motors. */
        fun isRumble(byte: Byte) = byte.toInt() and 0xff >= MOTOR_BASE

        /** What's new after the PC said this over Bluetooth, or null if it's about something else. */
        fun decode(byte: Byte, before: Feedback): Feedback? {
            val said = byte.toInt() and 0xff
            return when {
                said >= MOTOR_BASE -> ((said - MOTOR_BASE) * 2).let { before.copy(large = it, small = it) }
                said - PLAYER_BASE in 0..MAX_PLAYER -> before.copy(player = said - PLAYER_BASE, lacksAdmin = false)
                said - LACKS_ADMIN_BASE in 0..MAX_PLAYER -> before.copy(player = said - LACKS_ADMIN_BASE, lacksAdmin = true)
                else -> null
            }
        }
    }
}
