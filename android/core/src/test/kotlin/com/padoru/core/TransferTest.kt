package com.padoru.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same examples are in the PC app's TransferTests.cs. */
class TransferTest {
    private val key = ByteArray(32) { it.toByte() }
    private val phone = ByteArray(16) { (it + 100).toByte() }
    private val pc = ByteArray(16) { (it + 200).toByte() }
    private val iv = ByteArray(16) { (it * 3).toByte() }

    @Test
    fun `the PC app seals the same way`() {
        assertEquals(FROM_PHONE, Transfer.Seal(key, true, phone, pc).close("Padoru".toByteArray(), iv).toHex())
        assertEquals(FROM_PC, Transfer.Seal(key, false, phone, pc).close("Padoru".toByteArray(), iv).toHex())
    }

    @Test
    fun `only opens exactly what was sent`() {
        val seal = Transfer.Seal(key, true, phone, pc)
        val sealed = seal.close(ByteArray(1000) { it.toByte() })
        assertArrayEquals(ByteArray(1000) { it.toByte() }, seal.open(sealed))
        for (at in listOf(0, 31, 32, 47, 48, sealed.lastIndex)) assertNull(seal.open(sealed.copyOf().also { it[at] = (it[at] + 1).toByte() }))
        for (size in listOf(0, 47, 48, sealed.size - 16, sealed.size - 1)) assertNull(seal.open(sealed.copyOf(size)))
        assertNull(Transfer.Seal(key, false, phone, pc).open(sealed))
        assertNull(Transfer.Seal(key, true, phone, phone).open(sealed))
        assertNull(Transfer.Seal(phone, true, phone, pc).open(sealed))
    }

    @Test
    fun `reads what was written, unless it ends early or is too large`() {
        val out = ByteArrayOutputStream()
        var last = 0f
        Transfer.write(out, ByteArray(200_000) { it.toByte() }) { last = it }
        assertEquals(1f, last, 0f)
        assertArrayEquals(ByteArray(200_000) { it.toByte() }, Transfer.read(ByteArrayInputStream(out.toByteArray())))
        assertThrows(IOException::class.java) { Transfer.read(ByteArrayInputStream(out.toByteArray().copyOf(100_000))) }
        assertThrows(IOException::class.java) { Transfer.read(ByteArrayInputStream(Transfer.number(-1))) }
        assertThrows(IOException::class.java) { Transfer.read(ByteArrayInputStream(Transfer.number(Int.MAX_VALUE))) }
    }

    @Test
    fun `pieces make the same again`() {
        for (size in listOf(1, 470, 471, 472, 5000)) {
            val all = ByteArray(size) { (it * 7).toByte() }
            val parts = Parts(all)
            val joiner = Parts.Joiner(parts.start)
            val last = parts.count - 1
            for (at in 0 until last) {
                assertTrue(CableProtocol.part(parts.part(at)).size == 480)
                assertNull(joiner.add(parts.part(at)))
                assertNull(joiner.add(parts.part(at))) // Twice does no harm.
            }
            assertArrayEquals(all, joiner.add(parts.part(last)))
        }
    }

    @Test
    fun `notices a missing or changed piece`() {
        val parts = Parts(ByteArray(2000) { it.toByte() })
        val missing = Parts.Joiner(parts.start).apply { add(parts.part(0)) }
        assertNull(missing.add(parts.part(2)))
        assertTrue(missing.isBroken)
        val changed = Parts.Joiner(parts.start)
        for (at in 0 until parts.count) assertNull(changed.add(parts.part(at).also { it[10] = 99 }))
        assertTrue(changed.isBroken)
        assertTrue(Parts.Joiner(Transfer.number(-5) + ByteArray(32)).isBroken)
    }

    @Test
    fun `reads the PC's list, and nothing that's damaged`() {
        val one = Backup.entriesIn(LISTED.hexToBytes())!!.single()
        assertEquals(Backup.Entry("ab", "0102030405060708", "cd", "My layout", "ef", 1_800_000_000_000, 1234), one)
        for (size in 3 until LISTED.length / 2) assertNull(Backup.entriesIn(LISTED.hexToBytes().copyOf(size)))
        assertEquals(Backup.Problem.NOT_SAVED, Backup.problemIn(byteArrayOf(2)))
        assertEquals(Backup.Problem.UNKNOWN, Backup.problemIn(byteArrayOf()))
    }

    private companion object {
        const val FROM_PHONE = "46aa774f83af502dcdfc76e01611546ff17f3d24b4c8a5cb90f0908a0d7bfa82000306090c0f1215181b1e2124272a2d0cc7106e025d63461e4cafa3a3f8c6d0"
        const val FROM_PC = "74dc8db57436b5148a25c0401e2baf465d2598642fb56cc773d3840aaae739d2000306090c0f1215181b1e2124272a2d640d338143063ccf73f5f720ecaeeab8"
        const val LISTED = "000100" + "02006162" + "100030313032303330343035303630373038" + "02006364" + "09004d79206c61796f7574" + "02006566" + "00505c18a3010000" + "d2040000"
    }
}
