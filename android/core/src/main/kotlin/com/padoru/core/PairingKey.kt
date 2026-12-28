package com.padoru.core

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement

/** What both sides work out while pairing. Only [code] is ever shown, and [key] is never sent. */
class Secrets(val key: ByteArray, val code: String)

/**
 * This phone's half of one pairing (ECDH on P-256). Must match the PC app's PairingKey.cs.
 *
 * Someone in the middle ends up with a different [Secrets.code] on each side, so the one the user types in is wrong.
 * They can't try keys until the codes match, because the phone commits to its key before seeing the PC's. So use each
 * one only once.
 */
class PairingKey(private val pair: KeyPair = generate()) {
    /** X then Y, 32 bytes each. */
    val public: ByteArray = (pair.public as ECPublicKey).w.let { fixed(it.affineX) + fixed(it.affineY) }
    val commitment: ByteArray = MessageDigest.getInstance("SHA-256").digest(public)

    /** Returns null if [pcPublic] isn't a valid key. */
    fun agree(pcPublic: ByteArray, pcId: String, phoneId: String): Secrets? {
        val shared = try {
            val point = ECPoint(BigInteger(1, pcPublic.copyOf(SIZE)), BigInteger(1, pcPublic.copyOfRange(SIZE, 2 * SIZE)))
            val key = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, (pair.public as ECPublicKey).params))
            KeyAgreement.getInstance("ECDH").run {
                init(pair.private)
                doPhase(key, true)
                generateSecret()
            }
        } catch (_: GeneralSecurityException) {
            return null
        }
        val master = MessageDigest.getInstance("SHA-256").digest(shared)
        val both = pcId.hexToBytes() + phoneId.hexToBytes() + pcPublic + public
        val number = ByteBuffer.wrap(hmac(master, "code".toByteArray() + both)).int.toUInt() % 1_000_000u
        return Secrets(hmac(master, "key".toByteArray() + both), number.toString().padStart(6, '0'))
    }

    companion object {
        private const val SIZE = 32

        private fun generate(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

        /** BigInteger drops leading zeros and may add one for the sign. */
        private fun fixed(value: BigInteger): ByteArray {
            val bytes = value.toByteArray()
            return ByteArray(maxOf(0, SIZE - bytes.size)) + bytes.takeLast(SIZE)
        }
    }
}
