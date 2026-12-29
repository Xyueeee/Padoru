package com.padoru.core

import java.io.ByteArrayOutputStream

/**
 * Fits messages into MIDI, which only allows 7 bits in each byte. Must match the PC app's MidiFraming.cs: every 7 bytes get
 * another one before them, with their top bits.
 */
class MidiFraming {
    private val received = ByteArrayOutputStream()
    private var isInside = false

    /** Calls [onMessage] with each message that this completes. They can arrive in pieces. */
    fun read(data: ByteArray, offset: Int, count: Int, onMessage: (ByteArray) -> Unit) {
        for (i in offset until offset + count) {
            val part = data[i].toInt() and 0xFF
            when {
                part >= FIRST_REALTIME -> Unit // Allowed anywhere, and means nothing here.
                part == START -> {
                    received.reset()
                    isInside = true
                }
                part == END && isInside -> {
                    isInside = false
                    val message = received.toByteArray()
                    if (message.firstOrNull() == EXPERIMENTAL) onMessage(unwrap(message))
                }
                part >= TOP_BIT || received.size() == MAX_SIZE -> isInside = false
                isInside -> received.write(part)
            }
        }
    }

    private fun unwrap(received: ByteArray): ByteArray {
        val message = ByteArrayOutputStream()
        for (group in received.drop(1).chunked(GROUP + 1)) {
            val top = group.first().toInt()
            group.drop(1).forEachIndexed { i, low -> message.write(low.toInt() or (top shr i and 1 shl 7)) }
        }
        return message.toByteArray()
    }

    companion object {
        private const val START = 0xF0
        private const val EXPERIMENTAL: Byte = 0x7D
        private const val END = 0xF7
        private const val FIRST_REALTIME = 0xF8
        private const val TOP_BIT = 0x80
        private const val GROUP = 7
        private const val MAX_SIZE = 256

        fun wrap(message: ByteArray): ByteArray {
            val wrapped = ByteArrayOutputStream()
            wrapped.write(START)
            wrapped.write(EXPERIMENTAL.toInt())
            for (group in message.toList().chunked(GROUP)) {
                wrapped.write(group.foldIndexed(0) { i, top, byte -> top or (byte.toInt() shr 7 and 1 shl i) })
                group.forEach { wrapped.write(it.toInt() and 0x7F) }
            }
            wrapped.write(END)
            return wrapped.toByteArray()
        }
    }
}
