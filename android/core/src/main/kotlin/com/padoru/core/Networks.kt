package com.padoru.core

object Networks {
    /** Whether two addresses are on the same network, going by how many bits the network's part has. */
    fun isSame(a: ByteArray, b: ByteArray, prefixBits: Int): Boolean =
        a.size == b.size && prefixBits > 0 && (0 until prefixBits).all { bit ->
            val mask = 0x80 shr bit % 8
            a[bit / 8].toInt() and mask == b[bit / 8].toInt() and mask
        }
}
