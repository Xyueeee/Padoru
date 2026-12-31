package com.padoru.core

import com.padoru.core.ConnectionChooser.Bluetooth
import com.padoru.core.ConnectionChooser.Connection
import com.padoru.core.ConnectionChooser.Wifi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionChooserTest {
    private val chooser = ConnectionChooser()
    private var moves = ModeSync.Moves(up = true, down = true)

    private fun check(expected: Connection, wifi: Wifi, bluetooth: Bluetooth, nowMs: Long, isWired: Boolean = false, isIdle: Boolean = true) =
        assertEquals(expected, chooser.choose(Mode.AUTOMATIC, isWired, wifi, bluetooth, isIdle, nowMs, moves))

    @Test fun `without switching up, a working connection stays`() {
        moves = ModeSync.Moves(up = false, down = true)
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 2_000)
        for (wifi in listOf(Wifi.CONNECTED, Wifi.TETHERED)) check(Connection.BLUETOOTH, wifi, Bluetooth.CONNECTED, 60_000, isWired = true)
        check(Connection.WIFI, Wifi.PAIRING, Bluetooth.CONNECTED, 61_000) // The user has to see the code.
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 62_000, isWired = true)
        check(Connection.WIRED, Wifi.SEARCHING, Bluetooth.READY, 63_000, isWired = true) // That one was lost.
    }

    @Test fun `without switching up, choosing automatic keeps what works`() {
        moves = ModeSync.Moves(up = false, down = true)
        for (used in Connection.entries) {
            chooser.reset(used)
            check(used, Wifi.CONNECTED, Bluetooth.CONNECTED, 0, isWired = true)
            check(used, Wifi.CONNECTED, Bluetooth.CONNECTED, 60_000, isWired = true)
        }
        moves = ModeSync.Moves(up = true, down = true)
        chooser.reset(Connection.BLUETOOTH)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.CONNECTED, 0) // It takes the best one at once.
    }

    @Test fun `without switching down, a lost connection is waited for`() {
        moves = ModeSync.Moves(up = true, down = false)
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 2_000) // Nothing worked yet, so anything is fine.
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.CONNECTED, 3_000)
        check(Connection.WIFI, Wifi.TETHERED, Bluetooth.CONNECTED, 4_000)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 5_000)
        assertEquals("Wi-Fi without the cable is a step down too", true, chooser.isWaiting)
        check(Connection.WIFI, Wifi.TETHERED, Bluetooth.READY, 6_000)
        assertEquals(false, chooser.isWaiting)
        check(Connection.WIRED, Wifi.TETHERED, Bluetooth.READY, 7_000, isWired = true)
        check(Connection.WIRED, Wifi.CONNECTED, Bluetooth.READY, 60_000)
        assertEquals(true, chooser.isWaiting)
        check(Connection.WIFI, Wifi.TETHERED, Bluetooth.READY, 61_000) // As good.

        moves = ModeSync.Moves(up = true, down = true)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 90_000)
        assertEquals("allowing it again ends the wait", false, chooser.isWaiting)
    }

    @Test fun `without switching down, choosing it again starts over`() {
        moves = ModeSync.Moves(up = true, down = false)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 0)
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 60_000)
        chooser.reset()
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 70_000)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 72_000)
    }

    @Test fun `the cable always goes first`() {
        check(Connection.WIRED, Wifi.CONNECTED, Bluetooth.CONNECTED, 0, isWired = true)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 60_000)
        check(Connection.WIRED, Wifi.UNUSED, Bluetooth.CONNECTED, 60_100, isWired = true)
        check(Connection.BLUETOOTH, Wifi.UNUSED, Bluetooth.READY, 60_200)
    }

    @Test fun `Wi-Fi gets a moment to be found first`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 1_999)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 2_000)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.CONNECTED, 60_000)
    }

    @Test fun `tethering takes over from Bluetooth at once`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 4_000)
        check(Connection.BLUETOOTH, Wifi.CONNECTED, Bluetooth.CONNECTED, 5_000)
        check(Connection.WIFI, Wifi.TETHERED, Bluetooth.CONNECTED, 5_100)
    }

    @Test fun `Bluetooth steps in at once when a connection is lost, also during a game`() {
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 0)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 5_000, isIdle = false)
        chooser.reset()
        check(Connection.WIRED, Wifi.SEARCHING, Bluetooth.READY, 10_000, isWired = true)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 15_000, isIdle = false)
    }

    @Test fun `Wi-Fi steps in at once when the cable is unplugged, also during a game`() {
        check(Connection.WIRED, Wifi.CONNECTED, Bluetooth.READY, 0, isWired = true)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 5_000, isIdle = false)
    }

    @Test fun `a working connection is only left for a better one while nobody plays`() {
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 0)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 60_000, isWired = true, isIdle = false)
        check(Connection.WIRED, Wifi.CONNECTED, Bluetooth.READY, 60_100, isWired = true)
        check(Connection.WIRED, Wifi.CONNECTED, Bluetooth.READY, 60_200, isWired = true, isIdle = false)

        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 70_000, isIdle = false)
        for (wifi in listOf(Wifi.CONNECTED, Wifi.TETHERED)) for (isWired in listOf(false, true))
            check(Connection.BLUETOOTH, wifi, Bluetooth.CONNECTED, 90_000, isWired, isIdle = false)
        check(Connection.WIRED, Wifi.SEARCHING, Bluetooth.CONNECTED, 90_100, isWired = true)
    }

    @Test fun `one that doesn't work is left at once`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.UNAVAILABLE, 0)
        check(Connection.WIRED, Wifi.SEARCHING, Bluetooth.UNAVAILABLE, 100, isWired = true, isIdle = false)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 5_000, isIdle = false)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 5_100, isIdle = false)
    }

    @Test fun `without a Bluetooth PC it keeps looking over Wi-Fi`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.UNAVAILABLE, 0)
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.UNAVAILABLE, 60_000)
    }

    /** Or weak Wi-Fi would make games lose the controller over and over. */
    @Test fun `working Bluetooth is only given up for steady Wi-Fi`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 4_000)
        check(Connection.BLUETOOTH, Wifi.CONNECTED, Bluetooth.CONNECTED, 10_000)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.CONNECTED, 13_000)
        check(Connection.BLUETOOTH, Wifi.CONNECTED, Bluetooth.CONNECTED, 14_000)
        check(Connection.BLUETOOTH, Wifi.CONNECTED, Bluetooth.CONNECTED, 18_999)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.CONNECTED, 19_000)
    }

    @Test fun `Bluetooth that isn't connected is given up at once`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 4_000)
        check(Connection.WIFI, Wifi.CONNECTED, Bluetooth.READY, 5_000)
    }

    @Test fun `pairing over Wi-Fi isn't cut off`() {
        check(Connection.WIFI, Wifi.PAIRING, Bluetooth.READY, 0)
        check(Connection.WIFI, Wifi.PAIRING, Bluetooth.READY, 60_000)
    }

    @Test fun `pairing over Wi-Fi shows its code, also on the cable`() {
        for (up in listOf(true, false)) {
            chooser.reset()
            moves = ModeSync.Moves(up, down = true)
            check(Connection.WIRED, Wifi.SEARCHING, Bluetooth.READY, 0, isWired = true)
            check(Connection.WIFI, Wifi.PAIRING, Bluetooth.READY, 1_000, isWired = true)
            check(Connection.WIFI, Wifi.PAIRING, Bluetooth.READY, 60_000, isWired = true, isIdle = false)
            check(Connection.WIRED, Wifi.CONNECTED, Bluetooth.READY, 61_000, isWired = true, isIdle = false) // It never stopped working.
            check(Connection.WIRED, Wifi.CONNECTED, Bluetooth.READY, 62_000, isWired = true, isIdle = false)
        }
    }

    @Test fun `picking Wi-Fi gives it another chance`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.CONNECTED, 4_000)
        chooser.reset()
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.CONNECTED, 5_000)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.CONNECTED, 9_000)
    }

    @Test fun `shows the pairing code even while Bluetooth works`() {
        val chooser = ConnectionChooser()
        chooser.choose(Mode.AUTOMATIC, false, ConnectionChooser.Wifi.UNUSED, ConnectionChooser.Bluetooth.CONNECTED, true, 0)
        assertEquals(
            ConnectionChooser.Connection.WIFI,
            chooser.choose(Mode.AUTOMATIC, false, ConnectionChooser.Wifi.PAIRING, ConnectionChooser.Bluetooth.CONNECTED, true, 100),
        )
    }

    @Test fun `picks the PC on the cable by itself`() {
        assertEquals(true, ConnectionChooser.shouldPick("a", picked = null, Mode.AUTOMATIC, isOnCable = true, isPaired = true))
    }

    @Test fun `leaves other PCs to the user`() {
        assertEquals(false, ConnectionChooser.shouldPick("a", picked = null, Mode.TETHERING, isOnCable = false, isPaired = true))
        assertEquals(false, ConnectionChooser.shouldPick("a", picked = "a", Mode.TETHERING, isOnCable = true, isPaired = true))
    }

    @Test fun `keeps the PC or mode that the user picked`() {
        assertEquals(false, ConnectionChooser.shouldPick("a", picked = "b", Mode.AUTOMATIC, isOnCable = true, isPaired = true))
        assertEquals(false, ConnectionChooser.shouldPick("a", picked = null, Mode.WIFI, isOnCable = true, isPaired = true))
        assertEquals(false, ConnectionChooser.shouldPick("a", picked = null, Mode.PLAIN, isOnCable = true, isPaired = true))
    }

    @Test fun `tethering counts as the newest choice if the user asks for it`() {
        assertEquals(true, ConnectionChooser.shouldPick("a", picked = "b", Mode.TETHERING, isOnCable = true, isPaired = true))
    }

    @Test fun `uses only what the user chose, whatever else is there`() {
        val expected = mapOf(
            Mode.WINUSB to Connection.WIRED, Mode.MIDI to Connection.WIRED, Mode.TETHERING to Connection.WIFI,
            Mode.WIFI to Connection.WIFI, Mode.BLUETOOTH to Connection.BLUETOOTH, Mode.PLAIN to Connection.BLUETOOTH,
        )
        for ((mode, connection) in expected) for (isWired in listOf(false, true)) for (wifi in Wifi.entries) for (bluetooth in Bluetooth.entries) {
            assertEquals("$mode", connection, chooser.choose(mode, isWired, wifi, bluetooth, true, 60_000))
        }
    }

    @Test fun `starts over once it's automatic again`() {
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 0)
        chooser.choose(Mode.WINUSB, false, Wifi.SEARCHING, Bluetooth.READY, true, 60_000)
        check(Connection.WIFI, Wifi.SEARCHING, Bluetooth.READY, 60_100)
        check(Connection.BLUETOOTH, Wifi.SEARCHING, Bluetooth.READY, 64_100)
    }

    @Test fun `only sends input the way the user chose`() {
        fun ranks(mode: Mode, isCableAllowed: Boolean = true) =
            listOf(true, false).map { ConnectionChooser.rank(mode, isOnCable = it, isCableAllowed) }
        assertEquals(listOf(2, 1), ranks(Mode.AUTOMATIC))
        assertEquals(listOf(0, 1), ranks(Mode.AUTOMATIC, isCableAllowed = false))
        assertEquals(listOf(1, 0), ranks(Mode.TETHERING))
        assertEquals(listOf(0, 0), ranks(Mode.TETHERING, isCableAllowed = false))
        assertEquals(listOf(0, 1), ranks(Mode.WIFI))
        for (mode in listOf(Mode.WINUSB, Mode.MIDI, Mode.BLUETOOTH, Mode.PLAIN)) assertEquals(listOf(0, 0), ranks(mode))
    }

    @Test fun `doesn't ask to pair by itself`() {
        assertEquals(false, ConnectionChooser.shouldPick("a", picked = null, Mode.AUTOMATIC, isOnCable = true, isPaired = false))
        assertEquals(true, ConnectionChooser.shouldPick("a", picked = null, Mode.TETHERING, isOnCable = true, isPaired = false))
    }

    /** Whatever is set up or not, and in whatever order things come and go, someone who plays is only moved if they have to be. */
    @Test fun `only uses what is set up`() {
        for (hasWifi in listOf(false, true)) for (hasBluetooth in listOf(false, true)) for (seed in 1..50) {
            val random = kotlin.random.Random(seed)
            val chooser = ConnectionChooser()
            var last: Connection? = null
            for (step in 0..300) {
                val isWired = random.nextInt(4) == 0
                val wifi = if (!hasWifi) Wifi.UNUSED else listOf(Wifi.SEARCHING, Wifi.CONNECTED, Wifi.TETHERED).random(random)
                val bluetooth = when {
                    !hasBluetooth -> Bluetooth.UNAVAILABLE
                    last == Connection.BLUETOOTH && random.nextBoolean() -> Bluetooth.CONNECTED
                    else -> Bluetooth.READY
                }
                val isIdle = random.nextBoolean()
                val now = chooser.choose(Mode.AUTOMATIC, isWired, wifi, bluetooth, isIdle, step * 700L)
                val setup = "wifi=$hasWifi bluetooth=$hasBluetooth seed=$seed step=$step"
                if (!hasBluetooth) assertEquals(setup, false, now == Connection.BLUETOOTH)
                if (!isWired) assertEquals(setup, false, now == Connection.WIRED)
                val worked = when (last) {
                    Connection.WIRED -> isWired
                    Connection.WIFI -> wifi == Wifi.CONNECTED || wifi == Wifi.TETHERED
                    Connection.BLUETOOTH -> bluetooth == Bluetooth.CONNECTED
                    null -> false
                }
                if (worked && !isIdle) assertEquals(setup, last, now)
                last = now
            }
        }
    }

    @Test fun `hears that the PC doesn't know this phone if Wi-Fi is wanted, or could bring the cable back`() {
        for (mode in listOf(Mode.AUTOMATIC, Mode.WIFI, Mode.WINUSB, Mode.MIDI)) assertTrue(mode.name, ConnectionChooser.hearsUnpaired(mode, isOnCable = false))
        for (mode in listOf(Mode.BLUETOOTH, Mode.PLAIN, Mode.TETHERING)) assertFalse(mode.name, ConnectionChooser.hearsUnpaired(mode, isOnCable = false))
        assertTrue(ConnectionChooser.hearsUnpaired(Mode.TETHERING, isOnCable = true))
    }

    @Test fun `automatic always ends up on the best one that works, from any other`() {
        for (firstWired in listOf(true, false)) for (firstWifi in Wifi.entries) for (firstBluetooth in Bluetooth.entries)
            for (isWired in listOf(true, false)) for (wifi in Wifi.entries - Wifi.PAIRING) for (bluetooth in Bluetooth.entries) {
                val chooser = ConnectionChooser()
                for (ms in 0L..10_000 step 500) chooser.choose(Mode.AUTOMATIC, firstWired, firstWifi, firstBluetooth, isIdle = true, nowMs = ms)
                var last: Connection? = null
                for (ms in 10_500L..30_000 step 500) last = chooser.choose(Mode.AUTOMATIC, isWired, wifi, bluetooth, isIdle = true, nowMs = ms)
                val best = when {
                    isWired -> Connection.WIRED
                    wifi == Wifi.CONNECTED || wifi == Wifi.TETHERED -> Connection.WIFI
                    bluetooth != Bluetooth.UNAVAILABLE -> Connection.BLUETOOTH
                    else -> Connection.WIFI
                }
                assertEquals("$firstWired $firstWifi $firstBluetooth, then $isWired $wifi $bluetooth", best, last)
            }
    }

    @Test fun `what the user chose is never left, whatever happens`() {
        val own = mapOf(
            Mode.WINUSB to Connection.WIRED, Mode.MIDI to Connection.WIRED, Mode.TETHERING to Connection.WIFI,
            Mode.WIFI to Connection.WIFI, Mode.BLUETOOTH to Connection.BLUETOOTH, Mode.PLAIN to Connection.BLUETOOTH,
        )
        assertEquals(Mode.entries.toSet() - Mode.AUTOMATIC, own.keys)
        for ((mode, connection) in own) {
            val chooser = ConnectionChooser()
            var ms = 0L
            for (isWired in listOf(true, false)) for (wifi in Wifi.entries) for (bluetooth in Bluetooth.entries) for (isIdle in listOf(true, false)) {
                chooser.choose(Mode.AUTOMATIC, isWired, wifi, bluetooth, isIdle, ms)
                ms += 5_000
                assertEquals("$mode $isWired $wifi $bluetooth", connection, chooser.choose(mode, isWired, wifi, bluetooth, isIdle, ms))
            }
        }
    }
}
