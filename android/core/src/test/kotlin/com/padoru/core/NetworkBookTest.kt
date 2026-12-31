package com.padoru.core

import com.padoru.core.NetworkBook.Trust
import com.padoru.core.NetworkPrint.Security
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkBookTest {
    private val home = NetworkPrint("192.168.0.1/24", setOf("fe80::1"))
    private val cafe = NetworkPrint("192.168.0.1/24", setOf("fe80::2"))
    private var saved = ""
    private val book = NetworkBook { saved = it }

    /** Asked at 0 and again after it had time to settle, as the first look can be too early. */
    private fun NetworkBook.settled(print: NetworkPrint?, name: String = "wlan0"): Trust {
        for (now in 0L until NetworkBook.SETTLE_MS step 500) judge(name, print, now)
        return judge(name, print, NetworkBook.SETTLE_MS)
    }

    @Test fun `a new network is only asked about once it's settled`() {
        assertEquals(Trust.UNSURE, book.judge("wlan0", home, 0))
        assertEquals(Trust.UNSURE, book.judge("wlan0", home, NetworkBook.SETTLE_MS - 1))
        assertEquals(Trust.NEW, book.judge("wlan0", home, NetworkBook.SETTLE_MS))
    }

    @Test fun `an answer counts at once, and can be changed`() {
        book.answer("wlan0", home, true)
        assertEquals(Trust.YES, book.judge("wlan0", home, 0))
        book.answer("wlan0", home, false)
        assertEquals(Trust.NO, book.judge("wlan0", home, 0))
    }

    @Test fun `another network with the same address isn't the same one`() {
        book.answer("wlan0", home, true)
        assertEquals(Trust.NEW, book.settled(cafe))
        assertEquals("one that hides what tells them apart", Trust.NEW, book.settled(home.copy(routers = emptySet())))
        book.answer("wlan0", cafe, false)
        assertEquals(Trust.YES, book.judge("wlan0", home, 9_000))
        assertEquals(Trust.NO, book.judge("wlan0", cafe, 9_000))
    }

    @Test fun `its router can show up late, or be joined by another`() {
        val early = home.copy(routers = emptySet())
        book.judge("wlan0", early, 0)
        book.answer("wlan0", early, true)
        assertEquals(Trust.YES, book.judge("wlan0", home, 300))
        assertEquals("now it's known", Trust.NEW, book.settled(cafe, "wlan1"))
        val more = home.copy(routers = setOf("fe80::1", "fe80::9"))
        assertEquals(Trust.YES, book.judge("wlan1", more, 0))
        assertEquals(Trust.YES, book.judge("wlan2", home.copy(routers = setOf("fe80::9")), 0))
    }

    @Test fun `a router that wasn't there before means another network`() {
        book.answer("wlan0", home.copy(routers = emptySet()), true)
        assertEquals(Trust.NEW, book.settled(cafe, "wlan1"))
    }

    @Test fun `an open network isn't the one with a password`() {
        val plain = NetworkPrint("192.168.0.1/24", security = Security.CLOSED)
        book.answer("wlan0", plain, true)
        assertEquals(Trust.YES, book.judge("wlan1", plain, 0))
        assertEquals(Trust.NEW, book.settled(plain.copy(security = Security.OPEN), "wlan1"))
        assertEquals("not known on every phone", Trust.YES, book.judge("wlan2", plain.copy(security = Security.UNKNOWN), 0))
    }

    @Test fun `a network that this phone makes itself is its own`() {
        assertEquals("Android may only be late", Trust.UNSURE, book.judge("ap0", null, 0))
        assertEquals(Trust.OWN, book.settled(null, "ap0"))
        assertEquals("it joined another one", Trust.UNSURE, book.judge("ap0", home, NetworkBook.SETTLE_MS + 1))
        assertEquals("and left it", Trust.UNSURE, book.judge("ap0", null, NetworkBook.SETTLE_MS + 2))
    }

    @Test fun `what was seen long ago doesn't count as settled`() {
        assertEquals(Trust.OWN, book.settled(null))
        assertEquals(Trust.UNSURE, book.judge("wlan0", null, 60_000))
    }

    @Test fun `more than one at once`() {
        book.answer("wlan0", home, true)
        assertEquals(Trust.NEW, book.settled(cafe, "eth0"))
        assertEquals(Trust.YES, book.judge("wlan0", home, NetworkBook.SETTLE_MS))
        assertEquals(Trust.NEW, book.judge("eth0", cafe, NetworkBook.SETTLE_MS))
    }

    @Test fun `answers are kept, and damaged ones count as not given`() {
        book.answer("wlan0", home, true)
        book.answer("wlan0", cafe, false)
        val again = NetworkBook(saved) {}
        assertEquals(Trust.YES, again.judge("wlan0", home, 0))
        assertEquals(Trust.NO, again.judge("wlan0", cafe, 0))
        assertEquals(Trust.NEW, NetworkBook("yes\n\nmaybe 192.168.0.1/24 fe80::1\n") {}.settled(home))
    }

    @Test fun `it doesn't grow forever, and forgets the oldest`() {
        book.answer("wlan0", home, true)
        for (i in 1..NetworkBook.MAX) book.answer("wlan0", NetworkPrint("10.0.$i.1/24"), false)
        assertEquals(NetworkBook.MAX, saved.lines().size)
        assertTrue(book.settled(home) == Trust.NEW)
    }

    @Test fun `only its own and allowed networks may be used`() {
        assertEquals(setOf(Trust.OWN, Trust.YES), Trust.entries.filter { it.mayTalk }.toSet())
    }
}
