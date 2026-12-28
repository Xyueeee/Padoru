package com.padoru.controller

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.padoru.core.GamepadState
import com.padoru.core.GamepadTransport
import com.padoru.core.PairingKey
import com.padoru.core.ReportPacer
import com.padoru.core.Secrets
import com.padoru.core.WifiProtocol
import com.padoru.core.WifiProtocol.Message
import com.padoru.core.hexToBytes
import com.padoru.core.toHex
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Sends input to Padoru.exe over the local network. See [WifiProtocol] for how they find and trust each other.
 *
 * Listens for PCs whenever it's started, but only connects to the one picked with [select].
 */
class WifiGamepad(context: Context) : GamepadTransport {

    data class Pc(val id: String, val name: String)

    sealed interface Status {
        data object Searching : Status

        /** The PC is asking its user for this code. */
        data class Pairing(val code: String) : Status
        data object Connected : Status

        /** The PC is there, but doesn't know this phone any more. Picking it again pairs again. */
        data object Unpaired : Status
    }

    /** About the picked PC. Set and called on the main thread. */
    var onStatus: ((Status) -> Unit)? = null

    private class Seen(val pc: Pc, val atMs: Long)

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("wifi", Context.MODE_PRIVATE)
    private val phoneId = prefs.getString(PHONE_ID, null)
        ?: ByteArray(8).also(SecureRandom()::nextBytes).toHex().also { prefs.edit().putString(PHONE_ID, it).apply() }
    private val main = Handler(Looper.getMainLooper())
    private val worker = Handler(HandlerThread("padoru-wifi").apply { start() }.looper)
    private val seen = ConcurrentHashMap<String, Seen>()

    private val wifiManager = appContext.getSystemService(WifiManager::class.java)

    /** Lets broadcasts through on phones that filter them to save power. */
    private val broadcasts = wifiManager?.createMulticastLock("padoru")?.apply { setReferenceCounted(false) }

    /** Keeps Wi-Fi from napping between packets. Asleep, it misses most of the PC's beacons. */
    private val awake = wifiManager?.createWifiLock(WIFI_MODE, "padoru")?.apply { setReferenceCounted(false) }

    /** The picked PC, or null when using Bluetooth instead. */
    @Volatile
    var target: Pc? = prefs.getString(TARGET_ID, null)?.let { Pc(it, prefs.getString(TARGET_NAME, null).orEmpty()) }
        private set

    /** PCs running Padoru right now. */
    val nearby: List<Pc>
        get() = seen.values.filter { now() - it.atMs < SEEN_MS }.map { it.pc }.sortedBy { it.name }

    /** PCs that allowed this phone, whether they're there right now or not. The name is empty if it isn't known. */
    val paired: List<Pc>
        get() = prefs.all.keys.filter { it.startsWith(KEY) }.map { it.removePrefix(KEY) }
            .map { Pc(it, prefs.getString(NAME + it, null).orEmpty()) }.sortedBy { it.name }

    // Only touched on the worker thread.
    private var socket: DatagramSocket? = null
    private var session: ByteArray? = null
    private var sessionKey = ByteArray(0)
    private var sessionCommitment = ByteArray(0)
    private var address: SocketAddress? = null
    private var welcomedMs = 0L
    private var counter = 0
    private var latest = GamepadState()
    private var pacer = newPacer()

    /** Only after the user picks a PC, so nothing on the network can replace a saved key by itself. */
    private var mayPair = false
    private var pairingKey = PairingKey()
    private var pcPublic: ByteArray? = null
    private var offered: Secrets? = null

    override fun start() {
        worker.post {
            if (socket != null) return@post
            val new = try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(WifiProtocol.PORT))
                }
            } catch (e: IOException) {
                Log.w(TAG, "can't listen for PCs", e)
                return@post
            }
            socket = new
            target?.let { mayPair = keyFor(it.id) == null }
            broadcasts?.acquire()
            awake?.acquire()
            thread(name = "padoru-wifi-receive") { receive(new) }
        }
    }

    override fun stop() {
        worker.post {
            leave()
            socket?.close()
            socket = null
            seen.clear()
            if (broadcasts?.isHeld == true) broadcasts.release()
            if (awake?.isHeld == true) awake.release()
        }
    }

    override fun send(state: GamepadState) {
        worker.post {
            latest = state
            flush()
        }
    }

    fun select(pc: Pc) {
        target = pc
        prefs.edit().putString(TARGET_ID, pc.id).putString(TARGET_NAME, pc.name).apply()
        worker.post {
            leave()
            resetPairing(allow = true)
        }
    }

    /** Stops using Wi-Fi, but keeps listening for PCs. */
    fun deselect() {
        target = null
        prefs.edit().remove(TARGET_ID).remove(TARGET_NAME).apply()
        worker.post(::leave)
    }

    /** Also takes this phone off the PC's list, if it's connected. */
    fun unpair(pc: Pc) {
        val isTarget = pc.id == target?.id
        worker.post {
            val session = session
            val address = address
            if (isTarget && session != null && address != null) {
                // More than once, as any one of them can get lost.
                repeat(3) { transmit(WifiProtocol.unpair(phoneId, session, ++counter, sessionKey), address) }
                this.session = null
            }
            prefs.edit().remove(KEY + pc.id).remove(NAME + pc.id).apply()
        }
        if (isTarget) deselect()
    }

    private fun receive(socket: DatagramSocket) {
        val packet = DatagramPacket(ByteArray(WifiProtocol.MAX_SIZE), WifiProtocol.MAX_SIZE)
        while (!socket.isClosed) {
            try {
                packet.length = WifiProtocol.MAX_SIZE
                socket.receive(packet)
            } catch (e: IOException) {
                Thread.sleep(100) // Closed, which ends the loop, or a network problem that could repeat at once.
                continue
            }
            val message = WifiProtocol.read(packet.data, packet.length) ?: continue
            val from = packet.socketAddress
            worker.post { if (this.socket === socket) handle(message, from) }
        }
    }

    private fun handle(message: Message, from: SocketAddress) {
        if (message is Message.Beacon) {
            seen.values.removeAll { now() - it.atMs >= SEEN_MS }
            // The limit keeps a flood of made-up PCs from filling the memory.
            if (seen.size < MAX_SEEN || seen.containsKey(message.pcId)) seen[message.pcId] = Seen(Pc(message.pcId, message.name), now())
        }
        if (message.pcId != target?.id) return
        when (message) {
            is Message.Beacon ->
                if (session == null) {
                    val hasKey = keyFor(message.pcId) != null
                    transmit(WifiProtocol.join(phoneId, hasKey, pairingKey.commitment, phoneName()), from)
                }
            is Message.PcKey ->
                if (session == null) {
                    // Only a hint, as anyone could have sent this, so keep the key.
                    if (mayPair) pair(message, from) else report(Status.Unpaired)
                }
            is Message.Welcome -> welcome(message, from)
        }
    }

    private fun welcome(message: Message.Welcome, from: SocketAddress) {
        if (session != null) {
            val isCurrent = message.session.contentEquals(session) && message.isFor(sessionCommitment, sessionKey)
            if (isCurrent) welcomedMs = now()
            return
        }
        val commitment = pairingKey.commitment
        val key = listOfNotNull(offered?.key, keyFor(message.pcId)).firstOrNull { message.isFor(commitment, it) } ?: return
        Log.i(TAG, "wifi connected")
        prefs.edit().putString(KEY + message.pcId, key.toHex()).putString(NAME + message.pcId, target?.name).apply()
        resetPairing(allow = false)
        session = message.session
        sessionKey = key
        sessionCommitment = commitment
        address = from
        welcomedMs = now()
        pacer = newPacer()
        report(Status.Connected)
        flush()
    }

    private fun pair(message: Message.PcKey, from: SocketAddress) {
        // The first answer counts. Trying others until the codes match would defeat the point of them.
        if (pcPublic == null) {
            val secrets = pairingKey.agree(message.public, message.pcId, phoneId) ?: return
            pcPublic = message.public
            offered = secrets
        }
        offered?.let { report(Status.Pairing(it.code)) } // Every time, as the screen may have been closed meanwhile.
        if (message.public.contentEquals(pcPublic)) transmit(WifiProtocol.reveal(phoneId, pairingKey.public), from)
    }

    private fun resetPairing(allow: Boolean) {
        mayPair = allow
        pairingKey = PairingKey()
        pcPublic = null
        offered = null
    }

    private val flushRunnable = Runnable { flush() }

    private fun flush() {
        worker.removeCallbacks(flushRunnable)
        val session = session ?: return
        val address = address ?: return
        val now = now()
        if (now - welcomedMs > LOST_MS) {
            Log.i(TAG, "wifi lost")
            this.session = null
            report(Status.Searching)
            return
        }
        if (pacer.delayFor(latest, now) == 0L) {
            transmit(WifiProtocol.input(phoneId, session, ++counter, latest, sessionKey), address)
            // Counts as sent even if it failed, since the state goes out again shortly anyway.
            pacer.sent(latest, now)
        }
        worker.postDelayed(flushRunnable, pacer.delayFor(latest, now))
    }

    /** Lets go of everything on the PC and forgets the session. */
    private fun leave() {
        latest = GamepadState()
        val session = session ?: return
        this.session = null
        val address = address ?: return
        // More than once, as any one of them can get lost.
        repeat(3) { transmit(WifiProtocol.input(phoneId, session, ++counter, latest, sessionKey), address) }
    }

    private fun transmit(packet: ByteArray, to: SocketAddress) {
        try {
            socket?.send(DatagramPacket(packet, packet.size, to))
        } catch (e: IOException) {
            Log.d(TAG, "wifi send failed", e)
        }
    }

    private fun report(status: Status) {
        main.post { onStatus?.invoke(status) }
    }

    private fun keyFor(pcId: String) = prefs.getString(KEY + pcId, null)?.hexToBytes()

    private fun phoneName() = Settings.Global.getString(appContext.contentResolver, "device_name") ?: Build.MODEL

    private fun now() = SystemClock.uptimeMillis()

    private fun newPacer() = ReportPacer(intervalMs = 4, repeatMs = 20)

    private companion object {
        const val TAG = "Padoru"
        const val PHONE_ID = "phone_id"
        const val TARGET_ID = "target_id"
        const val TARGET_NAME = "target_name"
        const val KEY = "key_"
        const val NAME = "name_"
        const val SEEN_MS = 4_000L
        const val MAX_SEEN = 20
        const val LOST_MS = 2_000L

        @Suppress("DEPRECATION") // The replacement needs Android 10.
        val WIFI_MODE =
            if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
    }
}
