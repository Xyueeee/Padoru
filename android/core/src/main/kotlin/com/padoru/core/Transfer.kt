package com.padoru.core

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Brings one question to the PC and its answer back, such as a layout to keep. Must match the PC app's Transfer.cs.
 *
 * Over the network, the phone opens a port and tells the PC over their signed link, as Windows' firewall would ask the user if the
 * PC opened one. The PC connects and says a random number. Both sides' numbers and the key from pairing make the keys, which are
 * only for this one time. Everything is encrypted, and checked before it's decrypted.
 *
 * Over the cable, see [Parts]. There's no key there, and nothing leaves the cable, so it's only checked.
 */
object Transfer {
    const val NONCE_SIZE = 16

    /** The largest layout, and what's said about it. */
    const val MOST = LayoutFile.MOST_BYTES + 4096

    /** Nothing takes longer than this without any news. */
    const val SILENT_MS = 10_000
    private const val IV_SIZE = 16
    private const val MAC_SIZE = 32
    private const val STEP = 64 * 1024

    fun nonce() = ByteArray(NONCE_SIZE).also(SecureRandom()::nextBytes)

    /** One direction. What was said in one can't be played back in the other. */
    class Seal(key: ByteArray, isFromPhone: Boolean, phoneNonce: ByteArray, pcNonce: ByteArray) {
        private val side = (if (isFromPhone) "phone" else "pc").toByteArray()
        private val lock = SecretKeySpec(hmac(key, "Padoru lock ".toByteArray() + side + phoneNonce + pcNonce), "AES")
        private val check = hmac(key, "Padoru check ".toByteArray() + side + phoneNonce + pcNonce)

        fun close(plain: ByteArray, iv: ByteArray = nonce()): ByteArray {
            val body = iv + cipher(Cipher.ENCRYPT_MODE, iv).doFinal(plain)
            return hmac(check, body) + body
        }

        /** Null if it isn't exactly what the other side sent. */
        fun open(sealed: ByteArray): ByteArray? {
            if (sealed.size < MAC_SIZE + IV_SIZE) return null
            val body = sealed.copyOfRange(MAC_SIZE, sealed.size)
            if (!MessageDigest.isEqual(hmac(check, body), sealed.copyOf(MAC_SIZE))) return null
            return try { cipher(Cipher.DECRYPT_MODE, body.copyOf(IV_SIZE)).doFinal(body, IV_SIZE, body.size - IV_SIZE) } catch (_: GeneralSecurityException) { null }
        }

        private fun cipher(mode: Int, iv: ByteArray) = Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(mode, lock, IvParameterSpec(iv)) }
    }

    /** @param onPart How much of it is through, from 0 to 1. */
    fun write(to: OutputStream, what: ByteArray, onPart: (Float) -> Unit = {}) {
        to.write(number(what.size))
        for (start in what.indices step STEP) {
            to.write(what, start, minOf(STEP, what.size - start))
            onPart(minOf(start + STEP, what.size).toFloat() / what.size)
        }
        to.flush()
    }

    fun read(from: InputStream, onPart: (Float) -> Unit = {}): ByteArray {
        val size = ByteBuffer.wrap(ByteArray(4).also(DataInputStream(from)::readFully)).order(ByteOrder.LITTLE_ENDIAN).getInt()
        if (size !in 0..MOST + 1024) throw IOException("too large")
        val all = ByteArray(size)
        var done = 0
        while (done < size) {
            val length = from.read(all, done, minOf(STEP, size - done))
            if (length < 0) throw EOFException()
            done += length
            onPart(done.toFloat() / size)
        }
        return all
    }

    internal fun number(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
}

/**
 * Something large in pieces that fit on the cable. Larger ones arrived changed on some phones, and one that fills a whole USB
 * packet would be taken for the start of a longer one.
 */
class Parts(private val all: ByteArray) {
    val count = (all.size + SIZE - 1) / SIZE

    /** Says what's coming. The PC answers that it's ready. An older one doesn't. */
    val start get() = Transfer.number(all.size) + sha256(all)

    fun part(at: Int) = Transfer.number(at) + all.copyOfRange(at * SIZE, minOf((at + 1) * SIZE, all.size))

    /** Puts them together again. */
    class Joiner(start: ByteArray) {
        private val size = ByteBuffer.wrap(start).order(ByteOrder.LITTLE_ENDIAN).getInt()
        private val sum = start.copyOfRange(4, START_SIZE)
        private val all = if (size in 1..Transfer.MOST) ByteArray(size) else ByteArray(0)
        private var next = 0
        private val count = (all.size + SIZE - 1) / SIZE

        val part get() = if (count == 0) 0f else next.toFloat() / count

        /** Whether one is missing, or all are there but something changed. */
        var isBroken = all.isEmpty()
            private set

        /** Returns all of it once this was the last one. */
        fun add(piece: ByteArray): ByteArray? {
            if (isBroken || piece.size < 4) return null
            val at = ByteBuffer.wrap(piece).order(ByteOrder.LITTLE_ENDIAN).getInt()
            if (at < next) return null // Sent twice.
            val length = piece.size - 4
            if (at != next || length != minOf(SIZE, all.size - at * SIZE)) return null.also { isBroken = true }
            piece.copyInto(all, at * SIZE, 4)
            next++
            if (next < count) return null
            if (sha256(all).contentEquals(sum)) return all
            isBroken = true
            return null
        }
    }

    companion object {
        /** With what's in front of it, 480 bytes. */
        const val SIZE = 471
        const val START_SIZE = 4 + 32
    }
}

internal fun sha256(of: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(of)

/** What the phone asks the PC about its backups, and what that answers. */
object Backup {
    /** @property layout Its id on the phone with the id [phone]. @property print See [printOf]. */
    data class Entry(val id: String, val phone: String, val layout: String, val name: String, val print: String, val atMs: Long, val size: Int)

    enum class Problem { NOT_THERE, NOT_SAVED, UNKNOWN }

    private const val LIST = 1
    private const val SAVE = 2
    private const val OPEN = 3
    private const val MAX_TEXT = 200

    /** Shows whether a layout or its macros changed since. Pictures count too, as their names come from what's in them. */
    fun printOf(layout: Profile, macros: Map<String, Macro>) = sha256(LayoutFile.write(layout, macros).toByteArray()).toHex()

    fun list(phone: String) = byteArrayOf(LIST.toByte()) + phone.hexToBytes()

    /** @param file See [LayoutFile.write]. */
    fun save(phone: String, layout: Profile, print: String, file: ByteArray) =
        byteArrayOf(SAVE.toByte()) + phone.hexToBytes() + text(layout.id) + text(layout.name) + text(print) + file

    fun open(phone: String, id: String) = byteArrayOf(OPEN.toByte()) + phone.hexToBytes() + text(id)

    /** Null if it worked. */
    fun problemIn(answer: ByteArray): Problem? = when (answer.firstOrNull()?.toInt()) {
        0 -> null
        1 -> Problem.NOT_THERE
        2 -> Problem.NOT_SAVED
        else -> Problem.UNKNOWN
    }

    /** What's in the answer to [open]. */
    fun fileIn(answer: ByteArray) = answer.copyOfRange(1, answer.size)

    /** What's in the answer to [list], or null if it's damaged. */
    fun entriesIn(answer: ByteArray): List<Entry>? = try {
        val from = ByteBuffer.wrap(answer, 1, answer.size - 1).order(ByteOrder.LITTLE_ENDIAN)
        List(from.getShort().toInt() and 0xFFFF) { Entry(text(from), text(from), text(from), cleanName(text(from), "Layout"), text(from), from.getLong(), from.getInt()) }
    } catch (_: RuntimeException) { // It ended too early, or a length is wrong.
        null
    }

    private fun text(of: String): ByteArray = of.take(MAX_TEXT).toByteArray().let { ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(it.size.toShort()).array() + it }

    private fun text(from: ByteBuffer): String = String(ByteArray(from.getShort().toInt() and 0xFFFF).also { from.get(it) })
}
