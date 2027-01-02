package com.padoru.core

import com.padoru.core.WifiProtocol.Message
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import kotlin.random.Random

/** The hex strings are also in the PC app's WifiHostTests.cs. If they change here, change them there. */
class WifiProtocolTest {
    private val key = ByteArray(32) { it.toByte() }

    @Test fun `reads the PC's announcement`() {
        assertEquals(Message.Beacon("1112131415161718", "B\u00fcro"), read("5061640101111213141516171842c3bc726f"))
    }

    @Test fun `asks to join`() {
        val packet = WifiProtocol.join("0102030405060708", hasKey = true, PHONE.commitment, name = "X\u00ff")
        assertEquals("506164010201020304050607080161a4666d8b3c149cb5bdaf96ceb7e90b34d8a744f49982da4aee1e200428e4e358c3bf", packet.toHex())
    }

    @Test fun `reads the PC's public key`() {
        val message = read("50616401031112131415161718d65a93977caa3d1b081852ff57a79e465f1660577304baead505dd3a48589cf350185e895372df6221ea3a137557e473fddb6755f05bd507c3c533fce9c91285") as Message.PcKey
        assertEquals("1112131415161718", message.pcId)
        assertArrayEquals(PC.public, message.public)
    }

    @Test fun `reveals its public key`() {
        assertEquals("506164010601020304050607080217e617f0b6443928278f96999e69a23a4f2c152bdf6d6cdf66e5b80282d4ed194a7debcb97712d2dda3ca85aa8765a56f45fc758599652f2897c65306e5794", WifiProtocol.reveal("0102030405060708", PHONE.public).toHex())
    }

    @Test fun `agrees on a key and a code`() {
        val secrets = PHONE.agree(PC.public, "1112131415161718", "0102030405060708")!!
        assertEquals("710fff1d3dce33244ec0bec3ecc32d1bff3a2be9ad49eff1c7ac2d4f361350e1", secrets.key.toHex())
        assertEquals("836856", secrets.code)
    }

    @Test fun `says and reads the mode, signed`() {
        val session = "2122232425262728".hexToBytes()
        assertEquals(
            "506164010901020304050607082122232425262728020100000201008343f009331adeca",
            WifiProtocol.mode("0102030405060708", session, 258, "020100".hexToBytes(), key).toHex(),
        )
        val packet = "506164010911121314151617182122232425262728020100000201026f1a1f29966a83c4"
        val message = read(packet) as Message.Mode
        assertEquals(ModeSync.State(Mode.MIDI, isNew = true, isCableAllowed = true), message.state)
        assertEquals(258, message.counter)
        assertArrayEquals(session, message.session)
        assertTrue(message.isSignedWith(key))
        assertFalse(message.isSignedWith(ByteArray(32)))
        assertFalse((read(packet.replace("0201026f", "0401026f")) as Message.Mode).isSignedWith(key))
        assertNull(read(packet.dropLast(2)))
    }

    @Test fun `reads the player number, signed`() {
        val packet = "506164010c11121314151617182122232425262728020100000280ffa1b8fa654416eaab"
        val message = read(packet) as Message.Feedback
        assertEquals(Feedback(2, 128, 255), message.feedback)
        assertEquals(258, message.counter)
        assertArrayEquals("2122232425262728".hexToBytes(), message.session)
        assertTrue(message.isSignedWith(key))
        assertFalse(message.isSignedWith(ByteArray(32)))
        assertFalse((read(packet.replace("0280ff", "0380ff")) as Message.Feedback).isSignedWith(key))
        assertNull(read(packet.dropLast(2)))
        assertNull(read(packet.replace("0280ff", "0980ff")))
    }

    @Test fun `reads and answers the question of the latency test, signed`() {
        val packet = "506164010d11121314151617182122232425262728020100002aaf4baf6282b94e59"
        val message = read(packet) as Message.Question
        assertEquals(42, message.number.toInt())
        assertTrue(message.isSignedWith(key))
        assertFalse((read(packet.replace("020100002a", "020100002b")) as Message.Question).isSignedWith(key))
        assertNull(read(packet.dropLast(2)))
        assertEquals("506164010e01020304050607082122232425262728020100002a3412e5c7d4768a4b292b", WifiProtocol.answer("0102030405060708", "2122232425262728".hexToBytes(), 258, 42, byteArrayOf(0x34, 0x12), key).toHex())
    }

    @Test fun `refuses an invalid public key`() {
        assertNull(PHONE.agree(ByteArray(64) { 1 }, "1112131415161718", "0102030405060708"))
    }

    @Test fun `new pairings use new keys`() {
        assertFalse(PairingKey().public.contentEquals(PairingKey().public))
        repeat(300) { assertEquals(64, PairingKey().public.size) }
    }

    @Test fun `trusts a welcome only with the right key`() {
        val message = read("506164010411121314151617182122232425262728af31d05088ce68b5") as Message.Welcome
        assertEquals("1112131415161718", message.pcId)
        assertArrayEquals("2122232425262728".hexToBytes(), message.session)
        assertTrue(message.isFor(PHONE.commitment, key))
        assertFalse("other key", message.isFor(PHONE.commitment, ByteArray(32)))
        assertFalse("other connection", message.isFor(PC.commitment, key))
    }

    @Test fun `sends signed input`() {
        val state = GamepadState(setOf(Button.A), leftX = 1f, leftY = -1f, leftTrigger = 1f, rightTrigger = 0.5f)
        assertEquals(
            "50616401050102030405060708212223242526272802010000010008ff7f018000000000ff801dea44ed29f2fded",
            WifiProtocol.input("0102030405060708", "2122232425262728".hexToBytes(), 258, state, key).toHex(),
        )
    }

    @Test fun `signs its request to unpair`() {
        assertEquals("50616401070102030405060708212223242526272802010000c82706e7f1f373ae", WifiProtocol.unpair("0102030405060708", "2122232425262728".hexToBytes(), 258, key).toHex())
    }

    @Test fun `ignores anything malformed`() {
        val welcome = "506164010411121314151617182122232425262728af31d05088ce68b5"
        for (length in 0 until welcome.length step 2) assertNull(read(welcome.take(length)))
        assertNull(read(welcome + "00"))
        assertNull(read("00" + welcome.drop(2)))
        assertNull("other version", read(welcome.replaceRange(6, 8, "02")))
        assertNull("unknown type", read(welcome.replaceRange(8, 10, "09")))
    }

    @Test fun `survives random packets`() {
        val random = Random(1)
        repeat(20_000) {
            val packet = random.nextBytes(random.nextInt(WifiProtocol.MAX_SIZE + 1))
            if (packet.size > 5) "50616401".hexToBytes().plus(random.nextInt(8).toByte()).copyInto(packet)
            WifiProtocol.read(packet, packet.size)
        }
    }

    @Test fun `hides line breaks in names and shortens long ones`() {
        val name = (read("5061640101" + "1112131415161718" + ("a\nb" + "x".repeat(200)).toByteArray().toHex()) as Message.Beacon).name
        assertTrue(name.startsWith("a b"))
        assertEquals(40, name.length)
    }

    private companion object {
        val PHONE = keyFrom("11".repeat(32), "0217e617f0b6443928278f96999e69a23a4f2c152bdf6d6cdf66e5b80282d4ed194a7debcb97712d2dda3ca85aa8765a56f45fc758599652f2897c65306e5794")
        val PC = keyFrom("22".repeat(32), "d65a93977caa3d1b081852ff57a79e465f1660577304baead505dd3a48589cf350185e895372df6221ea3a137557e473fddb6755f05bd507c3c533fce9c91285")

        fun keyFrom(private: String, public: String): PairingKey {
            val curve = AlgorithmParameters.getInstance("EC").run {
                init(ECGenParameterSpec("secp256r1"))
                getParameterSpec(ECParameterSpec::class.java)
            }
            val point = ECPoint(BigInteger(public.take(64), 16), BigInteger(public.drop(64), 16))
            val factory = KeyFactory.getInstance("EC")
            return PairingKey(
                KeyPair(
                    factory.generatePublic(ECPublicKeySpec(point, curve)),
                    factory.generatePrivate(ECPrivateKeySpec(BigInteger(private, 16), curve)),
                ),
            )
        }
    }

    private fun read(hex: String) = hex.hexToBytes().let { WifiProtocol.read(it, it.size) }
}
