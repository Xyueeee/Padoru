package com.padoru.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * What the phone and Padoru.exe say to each other over the local network. Must match the PC app's WifiMessage.cs.
 *
 * The PC always speaks first, because Windows' firewall then lets the answers in without asking the user:
 * 1. The PC announces itself with a beacon, a few times a second.
 * 2. The phone answers with a join.
 * 3. The first time, they pair: the PC sends a fresh public key, and the phone reveals the one it committed to in its
 *    join. Both work out a code, and the PC's user types in the phone's, which allows it if they match. See [PairingKey].
 * 4. The PC answers joins from allowed phones with a signed welcome, which starts a session. The signature also covers
 *    the join's commitment, which is new for every connection.
 * 5. The phone sends signed input, each carrying the controller's whole state, so a lost one doesn't matter.
 * 6. The PC repeats the welcome while input arrives, so the phone knows it's still there.
 *
 * Both sides also say how the user wants to connect, signed too. See [ModeSync].
 *
 * The PC also says which player this phone is, signed and counted like the mode. See [Feedback]. Versions before 1.4 ignore that.
 *
 * For its latency test, it asks a question, and the phone answers at once with the same number and [PressTimes]. Both are signed and counted too.
 *
 * For a backup, the phone says which port it opened. The PC connects to that. See [Transfer]. Versions before 1.6 ignore it.
 *
 * To unpair, a connected phone sends a signed unpair. A PC that unpaired a phone just treats it as a new one.
 */
object WifiProtocol {
    const val PORT = 47800
    const val MAX_SIZE = 256

    private const val BEACON = 1
    private const val JOIN = 2
    private const val PC_KEY = 3
    private const val WELCOME = 4
    private const val INPUT = 5
    private const val REVEAL = 6
    private const val UNPAIR = 7
    private const val MODE = 9 // 8, 10 and 11 are only for the cable.
    private const val FEEDBACK = 12
    private const val QUESTION = 13
    private const val ANSWER = 14
    private const val MEET = 15

    private const val HEADER_SIZE = 5
    private const val ID_SIZE = 8
    private const val PUBLIC_KEY_SIZE = 64
    private const val COUNTER_SIZE = 4
    private const val SIGNATURE_SIZE = 8
    private const val MAX_NAME = 40

    sealed interface Message {
        val pcId: String

        data class Beacon(override val pcId: String, val name: String) : Message
        class PcKey(override val pcId: String, val public: ByteArray) : Message
        class Welcome(override val pcId: String, val session: ByteArray, private val packet: ByteArray) : Message {
            /** Whether it answers the join with this [commitment], and isn't an old one played back. */
            fun isFor(commitment: ByteArray, key: ByteArray): Boolean {
                val end = packet.size - SIGNATURE_SIZE
                return MessageDigest.isEqual(signature(packet.copyOf(end) + commitment, key), packet.copyOfRange(end, packet.size))
            }
        }

        /** @property counter Goes up with every one, so that old ones can't be played back. */
        sealed class Signed(override val pcId: String, val session: ByteArray, val counter: Int, private val packet: ByteArray) : Message {
            fun isSignedWith(key: ByteArray): Boolean {
                val end = packet.size - SIGNATURE_SIZE
                return MessageDigest.isEqual(signature(packet.copyOf(end), key), packet.copyOfRange(end, packet.size))
            }
        }

        class Mode(pcId: String, session: ByteArray, counter: Int, val state: ModeSync.State, packet: ByteArray) : Signed(pcId, session, counter, packet)

        class Feedback(pcId: String, session: ByteArray, counter: Int, val feedback: com.padoru.core.Feedback, packet: ByteArray) :
            Signed(pcId, session, counter, packet)

        class Question(pcId: String, session: ByteArray, counter: Int, val number: Byte, packet: ByteArray) : Signed(pcId, session, counter, packet)
    }

    /** Returns null for anything that isn't a message from Padoru.exe. */
    fun read(buffer: ByteArray, length: Int): Message? {
        val body = HEADER_SIZE + ID_SIZE
        if (length < body || !buffer.copyOf(HEADER_SIZE - 1).contentEquals(header(0).copyOf(HEADER_SIZE - 1))) return null
        val packet = buffer.copyOf(length)
        val pcId = packet.copyOfRange(HEADER_SIZE, body).toHex()
        return when (packet[HEADER_SIZE - 1].toInt()) {
            BEACON -> Message.Beacon(pcId, cleanName(String(packet, body, length - body)))
            PC_KEY -> if (length == body + PUBLIC_KEY_SIZE) Message.PcKey(pcId, packet.copyOfRange(body, length)) else null
            WELCOME ->
                if (length != body + ID_SIZE + SIGNATURE_SIZE) null
                else Message.Welcome(pcId, packet.copyOfRange(body, body + ID_SIZE), packet)
            MODE, FEEDBACK, QUESTION -> {
                val start = body + ID_SIZE + COUNTER_SIZE
                if (length < start + SIGNATURE_SIZE) return null
                val session = packet.copyOfRange(body, body + ID_SIZE)
                val counter = ByteBuffer.wrap(packet, body + ID_SIZE, COUNTER_SIZE).order(ByteOrder.LITTLE_ENDIAN).getInt()
                val said = packet.copyOfRange(start, length - SIGNATURE_SIZE)
                when (packet[HEADER_SIZE - 1].toInt()) {
                    MODE -> ModeSync.decode(said)?.let { Message.Mode(pcId, session, counter, it, packet) }
                    FEEDBACK -> Feedback.decode(said)?.let { Message.Feedback(pcId, session, counter, it, packet) }
                    else -> said.singleOrNull()?.let { Message.Question(pcId, session, counter, it, packet) }
                }
            }
            else -> null
        }
    }

    /** [commitment] is for pairing in case the PC doesn't know this phone, and marks this connection either way. */
    fun join(phoneId: String, hasKey: Boolean, commitment: ByteArray, name: String): ByteArray =
        header(JOIN) + phoneId.hexToBytes() + (if (hasKey) 1 else 0).toByte() + commitment + name.take(MAX_NAME).toByteArray()

    fun reveal(phoneId: String, public: ByteArray): ByteArray = header(REVEAL) + phoneId.hexToBytes() + public

    /** [counter] must go up with every call, so the PC can ignore old and repeated packets. */
    fun input(phoneId: String, session: ByteArray, counter: Int, state: GamepadState, key: ByteArray): ByteArray {
        val packet = header(INPUT) + phoneId.hexToBytes() + session + bytes(counter) + HidGamepad.encode(state)
        return packet + signature(packet, key)
    }

    /** Shares its [counter] with [input]. */
    fun unpair(phoneId: String, session: ByteArray, counter: Int, key: ByteArray): ByteArray {
        val packet = header(UNPAIR) + phoneId.hexToBytes() + session + bytes(counter)
        return packet + signature(packet, key)
    }

    /** Shares its [counter] with [input]. The [state] is from [ModeSync.encode]. */
    fun mode(phoneId: String, session: ByteArray, counter: Int, state: ByteArray, key: ByteArray): ByteArray {
        val packet = header(MODE) + phoneId.hexToBytes() + session + bytes(counter) + state
        return packet + signature(packet, key)
    }

    /**
     * Says that the [Message.Question] with this [number] arrived. Shares its [counter] with [input].
     * @param times See [PressTimes.said].
     */
    fun answer(phoneId: String, session: ByteArray, counter: Int, number: Byte, times: ByteArray, key: ByteArray): ByteArray {
        val packet = header(ANSWER) + phoneId.hexToBytes() + session + bytes(counter) + number + times
        return packet + signature(packet, key)
    }

    /** Asks the PC to connect to this phone. Shares its [counter] with [input]. See [Transfer] for the [nonce]. */
    fun meet(phoneId: String, session: ByteArray, counter: Int, port: Int, nonce: ByteArray, key: ByteArray): ByteArray {
        val packet = header(MEET) + phoneId.hexToBytes() + session + bytes(counter) + port.toByte() + (port shr 8).toByte() + nonce
        return packet + signature(packet, key)
    }

    private fun bytes(number: Int) = ByteBuffer.allocate(COUNTER_SIZE).order(ByteOrder.LITTLE_ENDIAN).putInt(number).array()

    private fun header(type: Int) = byteArrayOf('P'.code.toByte(), 'a'.code.toByte(), 'd'.code.toByte(), 1, type.toByte())

    private fun signature(packet: ByteArray, key: ByteArray) = hmac(key, packet).copyOf(SIGNATURE_SIZE)

    private fun cleanName(name: String) = name.map { if (it.isISOControl()) ' ' else it }.joinToString("").take(MAX_NAME)
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

internal fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }
