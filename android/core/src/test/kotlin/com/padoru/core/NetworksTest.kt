package com.padoru.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworksTest {
    private val phone = byteArrayOf(192.toByte(), 168.toByte(), 42, 129.toByte())

    @Test fun `tells networks apart`() {
        assertTrue(Networks.isSame(phone, byteArrayOf(192.toByte(), 168.toByte(), 42, 10), 24))
        assertFalse(Networks.isSame(phone, byteArrayOf(192.toByte(), 168.toByte(), 43, 129.toByte()), 24))
        assertFalse(Networks.isSame(phone, byteArrayOf(192.toByte(), 168.toByte(), 42, 10), 25))
        assertFalse(Networks.isSame(phone, ByteArray(16), 24))
    }
}
