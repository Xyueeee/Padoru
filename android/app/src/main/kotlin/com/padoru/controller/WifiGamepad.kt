package com.padoru.controller

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.padoru.core.ConnectionChooser
import com.padoru.core.Feedback
import com.padoru.core.GamepadState
import com.padoru.core.GamepadTransport
import com.padoru.core.KeyCheck
import com.padoru.core.Mode
import com.padoru.core.ModeSync
import com.padoru.core.NetworkBook
import com.padoru.core.NetworkBook.Trust
import com.padoru.core.Networks
import com.padoru.core.PairingKey
import com.padoru.core.PressTimes
import com.padoru.core.ReportPacer
import com.padoru.core.Secrets
import com.padoru.core.Tries
import com.padoru.core.Ways
import com.padoru.core.WifiProtocol
import com.padoru.core.WifiProtocol.Message
import com.padoru.core.hexToBytes
import com.padoru.core.phoneIdOf
import com.padoru.core.toHex
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketAddress
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Sends input to Padoru.exe over the local network. See [WifiProtocol] for how they find and trust each other.
 *
 * Listens for PCs whenever it's started, but only connects to the one picked with [select]. That also lets the two agree
 * on a new mode while the input goes another way.
 *
 * On a network that the user didn't allow, it only listens. See [NetworkBook].
 */
class WifiGamepad(context: Context, private val modes: ModeSync) : GamepadTransport {

    data class Pc(val id: String, val name: String)

    sealed interface Status {
        data object Searching : Status

        /** The PC is asking its user for this code. */
        data class Pairing(val code: String) : Status

        /** In the way that the user chose. */
        data object Connected : Status

        /** The PC is there, but doesn't know this phone any more. Picking it again pairs again. */
        data object Unpaired : Status

        /** The PC can be heard, but doesn't answer. */
        data object Unanswered : Status
    }

    /** About the picked PC. Set and called on the main thread. */
    var onStatus: ((Status) -> Unit)? = null

    /** Called on the main thread if the PC has no place for this phone, while it was sending input. Says whether all are taken. */
    var onReplaced: ((ModeSync.Leave) -> Unit)? = null

    /** Called on the main thread when the PC says something new about this phone's virtual controller. */
    var onFeedback: ((Feedback) -> Unit)? = null

    /** Called on the main thread when [isOnNewNetwork] or what the user said about the network changed. */
    var onNetwork: (() -> Unit)? = null

    private class Seen(val pc: Pc, val atMs: Long, val from: SocketAddress)

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("wifi", Context.MODE_PRIVATE)
    val phoneId: String = prefs.getString(PHONE_ID, null)
        ?: (phoneIdOf(androidId()) ?: ByteArray(8).also(SecureRandom()::nextBytes).toHex()).also { prefs.edit().putString(PHONE_ID, it).apply() }

    /** Android's id for this app on this phone. It's still the same after reinstalling the app, so PCs know the phone again. */
    @SuppressLint("HardwareIds")
    private fun androidId(): String? = Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)

    private val main = Handler(Looper.getMainLooper())
    private val worker = Handler(HandlerThread("padoru-wifi").apply { start() }.looper)
    private val seen = ConcurrentHashMap<String, Seen>()

    private val wifiManager = appContext.getSystemService(WifiManager::class.java)

    /** Lets broadcasts through on phones that filter them to save power. */
    private val broadcasts = wifiManager?.createMulticastLock("padoru")?.apply { setReferenceCounted(false) }

    /** Keeps Wi-Fi from napping between packets. Asleep, it misses most of the PC's beacons. */
    private val awake = wifiManager?.createWifiLock(WIFI_MODE, "padoru")?.apply { setReferenceCounted(false) }

    private val savedTarget: Pc?
        get() = prefs.getString(TARGET_ID, null)?.let { Pc(it, prefs.getString(TARGET_NAME, null).orEmpty()) }

    /** The picked PC, or null if there's none. */
    @Volatile
    var target: Pc? = savedTarget
        private set

    /** Whether it's connected through the cable, as the phone shares its network over USB. Works like Wi-Fi otherwise. */
    @Volatile
    var isTethered = false
        private set

    /** Whether the PC is there and could take input, also if the user chose another connection. */
    @Volatile
    var isLinked = false
        private set

    /** Whether the phone shares its network over the cable, whatever the PC does with that. */
    val isSharing: Boolean
        get() = try {
            NetworkInterface.getNetworkInterfaces().asSequence().any { CABLE_NETWORK.containsMatchIn(it.name) && it.isUp && it.interfaceAddresses.isNotEmpty() }
        } catch (e: IOException) {
            false
        }

    /** PCs running Padoru right now. */
    val nearby: List<Pc>
        get() = seen.values.filter { now() - it.atMs < SEEN_MS }.map { it.pc }.sortedBy { it.name }

    /** PCs that allowed this phone, whether they're there right now or not. The name is empty if it isn't known. */
    val paired: List<Pc>
        get() = prefs.all.keys.filter { it.startsWith(KEY) }.map { it.removePrefix(KEY) }
            .map { Pc(it, prefs.getString(NAME + it, null).orEmpty()) }.sortedBy { it.name }

    private val networks = PhoneNetworks(appContext) { worker.post(::networksChanged) }

    /** Only touched on the worker thread. */
    private val book = NetworkBook(prefs.getString(NETWORKS, null).orEmpty()) { prefs.edit().putString(NETWORKS, it).apply() }

    /** Whether the picked PC is there, but only on a network that the user has to be asked about. */
    @Volatile
    var isOnNewNetwork = false
        private set

    /** What the user said about the network that this phone is on. Null if nothing yet, or if there's none. */
    @Volatile
    var isNetworkAllowed: Boolean? = null
        private set

    /** Whether this phone is on a network that PCs can be on. */
    val hasNetwork: Boolean get() = networks.all.any { it.isLocal && it.print != null }

    /** Whether a session that works may move to the cable, which can interrupt a game for a moment. */
    @Volatile
    var mayMove = true

    /** False after unpairing, or the PC on the cable would ask to pair again at once. */
    @Volatile
    private var mayPickByItself = true

    // Only touched on the worker thread.
    private var newMs = -SEEN_MS
    private var allowedMs = -SEEN_MS
    private var socket: DatagramSocket? = null
    private var session: ByteArray? = null
        set(value) {
            field = value
            isLinked = value != null
        }
    private var sessionKey = ByteArray(0)
    private var sessionCommitment = ByteArray(0)
    private var address: SocketAddress? = null
    private var welcomedMs = 0L
    private var counter = 0
    private var heardCounter = 0

    /** Whether the PC says its mode. Versions before 1.2 don't, and need input all the time to stay connected. */
    private var hearsModes = false
    private var startedMs = 0L

    /** Whether the PC takes input over the cable, as far as it said. */
    private var isCableAllowed = true
    private var isInUse = false

    /** See [look]. */
    private var onlyLooks = false
    private var isChosen = false
    private var inCharge: String? = null
    private var askingSinceMs: Long? = null
    private var askedMs = 0L
    private var isSending = false
    private var latest = GamepadState()
    private val presses = PressTimes()
    private var pacer = newPacer()

    /** Only after the user picks a PC, so nothing on the network can replace a saved key by itself. */
    private var mayPair = false

    /** Whether that's also for a mode that doesn't use Wi-Fi, as the user asked for it. */
    private var isPairingForCable = false
    private var pairingKey = PairingKey()
    private var pcPublic: ByteArray? = null
    private var offered: Secrets? = null
    private val keyCheck = KeyCheck()
    private val ways = Ways()
    private val tries = Tries()
    private var tryNumber = tries.current

    override fun start() = start(onlyLooks = false)

    /** Only finds out which PCs are there, without contacting any. For while the PC doesn't want this phone. [start] ends it. */
    fun look() = start(onlyLooks = true)

    private fun start(onlyLooks: Boolean) {
        worker.post {
            val isStarted = socket != null && !this.onlyLooks
            this.onlyLooks = onlyLooks
            if (socket == null && !listen() || isStarted || onlyLooks) return@post
            mayPair = KeyCheck.mayGoOn(mayPair, hasCode = offered != null, hasKey = target?.let { keyFor(it.id) } != null)
            allowPairing()
            stayAwake()
        }
    }

    private fun listen(): Boolean {
        val new = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(WifiProtocol.PORT))
            }
        } catch (e: IOException) {
            Log.w(TAG, "can't listen for PCs", e)
            return false
        }
        socket = new
        broadcasts?.acquire()
        networks.start()
        thread(name = "padoru-wifi-receive") { receive(new) }
        return true
    }

    override fun stop() {
        worker.post {
            leave()
            socket?.close()
            socket = null
            seen.clear()
            networks.stop()
            networksChanged()
            if (broadcasts?.isHeld == true) broadcasts.release()
            if (awake?.isHeld == true) awake.release()
        }
    }

    override fun send(state: GamepadState, touchedMs: Long) {
        worker.post {
            latest = state
            presses.held(state, touchedMs)
            flush()
        }
    }

    /**
     * Whether to send input, also if [Status] says that this isn't the way that the user chose.
     *
     * @param isChosen Whether it's the chosen connection, even if it doesn't work yet.
     */
    fun use(isWanted: Boolean, isChosen: Boolean) {
        worker.post {
            if (isInUse == isWanted && this.isChosen == isChosen) return@post
            isInUse = isWanted
            this.isChosen = isChosen
            if (!isWanted) latest = GamepadState()
            stayAwake()
            flush()
        }
    }

    /** Also while it's still looking for the PC, or it would miss most of the beacons. */
    private fun stayAwake() {
        val awake = awake ?: return
        if (socket != null && (isInUse || isChosen)) awake.acquire() else if (awake.isHeld) awake.release()
    }

    /** Sets which PC may change the mode. There's no session with another one, as the phone is only for one PC at a time. */
    fun talkTo(pcId: String?) {
        worker.post {
            inCharge = pcId
            if (session != null && target?.id != pcId) {
                Log.i(TAG, "wifi left, as another PC is on the cable")
                leave()
                report(Status.Searching)
            }
        }
    }

    /** Call this after the mode changed. */
    fun modeChanged() {
        mayPickByItself = true
        worker.post {
            val saved = savedTarget
            if (modes.mode != Mode.TETHERING && saved != null && saved.id != target?.id) switchTo(saved)
            allowPairing()
            if (session != null) reportConnection()
            sayMode()
            flush()
        }
    }

    /**
     * @param isForCable Whether to pair even if the chosen mode doesn't use Wi-Fi, see [ConnectionChooser.hearsUnpaired].
     * @param isUsersChoice Whether the user picked it, which also allows the network that it's on.
     */
    fun select(pc: Pc, isForCable: Boolean = false, isUsersChoice: Boolean = false) {
        mayPickByItself = true
        target = pc
        prefs.edit().putString(TARGET_ID, pc.id).putString(TARGET_NAME, pc.name).apply()
        val number = tries.next()
        worker.post {
            tryNumber = number
            leave()
            val from = seen[pc.id]?.takeIf { isUsersChoice && now() - it.atMs < SEEN_MS }?.from
            if (from != null && !trustOf(from).mayTalk) linkOf(from)?.let { answer(listOf(it), true) }
            isCableAllowed = true
            resetPairing(allow = true)
            isPairingForCable = isForCable
        }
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
                isTethered = false
            }
            prefs.edit().remove(KEY + pc.id).remove(NAME + pc.id).apply()
        }
        if (isTarget) {
            mayPickByItself = false
            forgetTarget()
        }
    }

    /** The PC that this is connected to. */
    class Peer(val address: InetAddress, val key: ByteArray)

    /** Null if there's none. Waits for the answer, so not for the main thread. */
    fun peer(): Peer? {
        val answer = CompletableFuture<Peer?>()
        worker.post { answer.complete(if (session == null) null else (address as? InetSocketAddress)?.address?.let { Peer(it, sessionKey) }) }
        return answer.get()
    }

    /** Asks the PC to connect to this [port]. See [com.padoru.core.Transfer]. */
    fun meet(port: Int, nonce: ByteArray) {
        worker.post {
            val session = session ?: return@post
            address?.let { transmit(WifiProtocol.meet(phoneId, session, ++counter, port, nonce, sessionKey), it) }
        }
    }

    /** The user said whether to use Wi-Fi on the network that this phone is on. */
    fun allowNetwork(isAllowed: Boolean) {
        worker.post {
            val here = networks.all.filter { it.isLocal && it.print != null }
            // Usually there's only one. With more, it's about the ones that were asked about.
            val asked = if (isOnNewNetwork) here.filter { trustOf(it) == Trust.NEW } else here
            if (!isAllowed && session != null && !isTethered) { // First, as nothing goes out after that.
                leave()
                report(Status.Searching)
            }
            answer(asked, isAllowed)
        }
    }

    private fun answer(links: List<PhoneNetworks.Link>, isAllowed: Boolean) {
        for (link in links) link.print?.let { book.answer(link.name, it, isAllowed) }
        Log.i(TAG, "network allowed=$isAllowed, ${links.size} of them")
        networksChanged()
    }

    private fun networksChanged() {
        trusts.clear()
        newMs = -SEEN_MS
        allowedMs = -SEEN_MS
        val answers = networks.all.filter { it.isLocal }.map(::trustOf)
        val before = isNetworkAllowed
        isNetworkAllowed = if (Trust.YES in answers) true else if (answers.isNotEmpty() && answers.all { it == Trust.NO }) false else null
        checkNew()
        if (isNetworkAllowed != before) main.post { onNetwork?.invoke() }
    }

    private fun checkNew() {
        val isNew = now() - newMs < SEEN_MS && now() - allowedMs >= SEEN_MS
        if (isNew == isOnNewNetwork) return
        isOnNewNetwork = isNew
        main.post { onNetwork?.invoke() }
    }

    // Looking it up for every message would hold up the input. Only touched on the worker thread.
    private val trusts = HashMap<InetAddress, Trust>()
    private var trustsMs = 0L

    /** Whether to send to this address, or listen to it. */
    private fun trustOf(other: SocketAddress): Trust {
        val address = (other as? InetSocketAddress)?.address ?: return Trust.UNSURE
        if (now() - trustsMs >= CABLE_MS) {
            trusts.clear()
            trustsMs = now()
        }
        return trusts.getOrPut(address) {
            if (isOnCable(other)) return@getOrPut Trust.OWN
            val adapter = adapterTo(address) ?: return@getOrPut Trust.UNSURE
            networks.all.find { it.adapter == adapter }?.let(::trustOf) ?: book.judge(adapter, null, now())
        }
    }

    private fun trustOf(link: PhoneNetworks.Link) = link.print?.let { book.judge(link.name, it, now()) } ?: Trust.UNSURE

    private fun linkOf(other: SocketAddress) =
        (other as? InetSocketAddress)?.address?.let(::adapterTo)?.let { adapter -> networks.all.find { it.adapter == adapter } }

    /** The adapter that this address is reached through. */
    private fun adapterTo(address: InetAddress): String? = try {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .find { it.interfaceAddresses.any { own -> Networks.isSame(own.address.address, address.address, own.networkPrefixLength.toInt()) } }?.name
    } catch (e: IOException) { // It just went away.
        null
    }

    /** Leaves the picked PC. It stays paired. */
    fun forgetTarget() {
        prefs.edit().remove(TARGET_ID).remove(TARGET_NAME).apply()
        target = null
        worker.post(::leave)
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
            if (seen.size < MAX_SEEN || seen.containsKey(message.pcId)) seen[message.pcId] = Seen(Pc(message.pcId, message.name), now(), from)
        }
        if (onlyLooks) return
        val isOnCable = isOnCable(from)
        if (message is Message.Beacon && mayPickByItself && ConnectionChooser.shouldPick(message.pcId, target?.id, modes.mode, isOnCable, keyFor(message.pcId) != null)) {
            Log.i(TAG, "picked the PC on the cable")
            switchTo(Pc(message.pcId, message.name)) // Not saved, so what the user picked before is used again next time.
        }
        if (message.pcId != target?.id) return
        val trust = trustOf(from)
        if (message is Message.Beacon) {
            if (trust == Trust.NEW) newMs = now() else if (trust.mayTalk) allowedMs = now()
            checkNew()
        }
        if (!trust.mayTalk) return // Whatever it is, even if it claims to be this phone's PC.
        // What it would be if the PC allows it. If it doesn't, it still has to hear that it should.
        val mayUse = ConnectionChooser.rank(modes.mode, isOnCable, isCableAllowed = true) > 0
        when (message) {
            is Message.Beacon -> {
                ways.heard(isOnCable, now())
                if (session != null) {
                    // The PC accepts a session from any address, so it carries on there.
                    if (rank(isOnCable) > rank(isTethered) && (mayMove || rank(isTethered) == 0)) {
                        address = from
                        isTethered = isOnCable
                        Log.i(TAG, if (isOnCable) "moved to tethering" else "moved to wifi")
                        reportConnection()
                        flush()
                    }
                } else {
                    val hasKey = keyFor(message.pcId) != null
                    if ((hasKey || mayUse) && (inCharge == null || inCharge == message.pcId)) {
                        ask(mayUse)
                        keyCheck.asked()
                        transmit(WifiProtocol.join(phoneId, keyCheck.saysKey(hasKey, mayPair), pairingKey.commitment, phoneName()), from)
                    }
                }
            }
            is Message.PcKey ->
                if (session == null && keyCheck.mayAnswer && if (mayPair) mayAnswer(from) || isPairingForCable else hearsUnpaired(from)) {
                    // The PC started over, so the code on the screen is no use any more, and [ask] gives up on it.
                    if (mayPair && pcPublic != null && !message.public.contentEquals(pcPublic)) return
                    askingSinceMs = null
                    // Only a hint, as anyone could have sent this, so keep the key.
                    if (mayPair) pair(message, from) else report(Status.Unpaired)
                }
            is Message.Welcome -> welcome(message, from)
            is Message.Mode -> hear(message)
            is Message.Question -> if (isGenuine(message)) transmit(WifiProtocol.answer(phoneId, session ?: return, ++counter, message.number, presses.said(), sessionKey), from)
            is Message.Feedback -> if (isGenuine(message)) main.post { onFeedback?.invoke(message.feedback) }
        }
    }

    private fun mayAnswer(from: SocketAddress) = ways.mayUse(modes.mode, isOnCable(from), now())

    private fun hearsUnpaired(from: SocketAddress) = mayAnswer(from) || ConnectionChooser.hearsUnpaired(modes.mode, isOnCable(from))

    /** Notices if the PC never answers, which guest networks and VPNs can cause. */
    private fun ask(mayUse: Boolean) {
        val now = now()
        if (now - askedMs > LOST_MS) askingSinceMs = null // It was gone meanwhile.
        askedMs = now
        val since = askingSinceMs ?: now.also { askingSinceMs = it }
        if (now - since < UNANSWERED_MS) return
        if (offered != null) resetPairing(allow = false) // The PC's user said no, or it started over. The user can try again.
        if (mayUse || isPairingForCable) report(Status.Unanswered)
    }

    /** Whether it's from the PC that this is connected to, and new. */
    private fun isGenuine(message: Message.Signed): Boolean {
        if (!message.session.contentEquals(session) || Integer.compareUnsigned(message.counter, heardCounter) <= 0) return false
        if (!message.isSignedWith(sessionKey)) return false
        heardCounter = message.counter
        return true
    }

    private fun hear(message: Message.Mode) {
        if (!isGenuine(message)) return
        hearsModes = true
        val leave = message.state.leave
        if (leave != null) { // Only counts for what's in use, as the user may have moved on meanwhile.
            if (isSending) main.post { onReplaced?.invoke(leave) }
            return
        }
        val wasCableAllowed = isCableAllowed
        isCableAllowed = message.state.isCableAllowed
        modes.hear(message.state)
        sayMode()
        if (isCableAllowed != wasCableAllowed) {
            reportConnection()
            flush()
        }
    }

    private fun sayMode() {
        val session = session ?: return
        address?.let { transmit(WifiProtocol.mode(phoneId, session, ++counter, modes.encode(), sessionKey), it) }
    }

    private fun rank(isOnCable: Boolean) = ConnectionChooser.rank(modes.mode, isOnCable, isCableAllowed)

    private fun reportConnection() = report(if (rank(isTethered) > 0) Status.Connected else Status.Searching)

    /** If it doesn't know this phone yet, the PC still asks its user. */
    private fun switchTo(pc: Pc) {
        leave()
        isCableAllowed = true
        target = pc
        resetPairing(allow = keyFor(pc.id) == null)
        report(Status.Searching)
    }

    private fun welcome(message: Message.Welcome, from: SocketAddress) {
        if (session != null) {
            val isCurrent = message.session.contentEquals(session) && message.isFor(sessionCommitment, sessionKey)
            if (isCurrent) welcomedMs = now()
            return
        }
        val commitment = pairingKey.commitment
        val key = listOfNotNull(offered?.key, keyFor(message.pcId)).firstOrNull { message.isFor(commitment, it) }
        if (key == null) {
            keyCheck.heardStrange()
            if (!keyCheck.isWrong) return
            askingSinceMs = null // It does answer.
            if (!mayPair && hearsUnpaired(from)) report(Status.Unpaired)
            return
        }
        Log.i(TAG, "wifi connected")
        prefs.edit().putString(KEY + message.pcId, key.toHex()).putString(NAME + message.pcId, target?.name).apply()
        resetPairing(allow = false)
        session = message.session
        sessionKey = key
        sessionCommitment = commitment
        address = from
        askingSinceMs = null
        heardCounter = 0
        hearsModes = false
        startedMs = now()
        isSending = false // The last session may have ended while it was.
        isTethered = isOnCable(from)
        welcomedMs = now()
        pacer = newPacer()
        reportConnection()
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
        transmit(WifiProtocol.reveal(phoneId, pairingKey.public), from)
        worker.removeCallbacks(quietRunnable)
        worker.postDelayed(quietRunnable, QUIET_MS)
    }

    /** The PC is gone, and by now it forgot about the code too. */
    private val quietRunnable = Runnable {
        if (offered == null) return@Runnable
        resetPairing(allow = target?.let { keyFor(it.id) } == null)
        report(Status.Searching)
    }

    /** A PC that was picked before but never paired may ask once the user chooses a mode. Automatic never asks by itself. */
    private fun allowPairing() {
        val pc = target ?: return
        if (modes.mode != Mode.AUTOMATIC && keyFor(pc.id) == null) mayPair = true
    }

    private fun resetPairing(allow: Boolean) {
        mayPair = allow
        isPairingForCable = false
        pairingKey = PairingKey()
        pcPublic = null
        offered = null
        keyCheck.reset()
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
            isTethered = false
            report(Status.Searching)
            return
        }
        val isWanted = isInUse
        if (!isWanted && hearsModes) {
            if (isSending) letGo(session, address)
            isSending = false
            worker.postDelayed(flushRunnable, LOST_MS)
            return
        }
        // The PC drops a session it hears nothing from. Even "nothing pressed" would interrupt the connection in use, so
        // this says the mode instead. Only an older PC doesn't answer that.
        if (!isWanted && now - startedMs < LEARN_MS) {
            sayMode()
            worker.postDelayed(flushRunnable, REPEAT_MODE_MS)
            return
        }
        isSending = true
        if (pacer.delayFor(latest, now) == 0L) {
            transmit(WifiProtocol.input(phoneId, session, ++counter, latest, sessionKey), address)
            // Counts as sent even if it failed, since the state goes out again shortly anyway.
            pacer.sent(latest, now)
            presses.sent()
        }
        worker.postDelayed(flushRunnable, pacer.delayFor(latest, now))
    }

    /** Lets go of everything on the PC and forgets the session. */
    private fun leave() {
        latest = GamepadState()
        val session = session ?: return
        this.session = null
        isTethered = false
        if (isSending) address?.let { letGo(session, it) } // Otherwise, the PC would take it for a new start.
        isSending = false
    }

    private fun letGo(session: ByteArray, address: SocketAddress) {
        // More than once, as any one of them can get lost.
        repeat(3) { transmit(WifiProtocol.input(phoneId, session, ++counter, GamepadState(), sessionKey), address) }
    }

    // Asking Android for every message would hold up the input. Only touched on the worker thread.
    private val onCable = HashMap<InetAddress, Boolean>()
    private var onCableMs = 0L

    private fun isOnCable(pc: SocketAddress): Boolean {
        val address = (pc as? InetSocketAddress)?.address ?: return false
        if (now() - onCableMs >= CABLE_MS) {
            onCable.clear()
            onCableMs = now()
        }
        return onCable.getOrPut(address) { findOnCable(address) }
    }

    private fun findOnCable(address: InetAddress): Boolean {
        return try {
            NetworkInterface.getNetworkInterfaces().asSequence().filter { CABLE_NETWORK.containsMatchIn(it.name) }
                .flatMap { it.interfaceAddresses }.any { Networks.isSame(it.address.address, address.address, it.networkPrefixLength.toInt()) }
        } catch (e: IOException) { // Just unplugged.
            false
        }
    }

    /** The only place that sends, so nothing gets around the check. */
    private fun transmit(packet: ByteArray, to: SocketAddress) {
        if (!trustOf(to).mayTalk) return
        try {
            socket?.send(DatagramPacket(packet, packet.size, to))
        } catch (_: IOException) {
            // Normal while there's no network. The state goes out again shortly, and losing the PC shows by itself.
        }
    }

    private fun report(status: Status) {
        val number = tryNumber
        main.post { if (tries.isCurrent(number)) onStatus?.invoke(status) }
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
        const val NETWORKS = "networks"
        const val SEEN_MS = 4_000L
        const val MAX_SEEN = 20

        /** How long the PC may take to say its mode, which has to be well within [LOST_MS]. */
        const val LEARN_MS = 500L
        const val REPEAT_MODE_MS = 50L

        /** The PC repeats itself every 150 ms. */
        const val LOST_MS = 1_000L
        const val UNANSWERED_MS = 6_000L

        /** The PC forgets its question after the same time. */
        const val QUIET_MS = 15_000L
        const val CABLE_MS = 1_000L

        /** What Android calls the network that it shares over USB. */
        val CABLE_NETWORK = Regex("^(rndis|usb|ncm|ecm)\\d")

        @Suppress("DEPRECATION") // The replacement needs Android 10.
        val WIFI_MODE =
            if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
    }
}
