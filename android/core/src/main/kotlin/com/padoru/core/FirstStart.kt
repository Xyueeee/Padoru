package com.padoru.core

/**
 * The way through the guide of the first start: find the PC, choose how to connect, connect. It's over once anything works,
 * as the PC can also connect by itself. Opened again later, it only ends with the way that was chosen in it.
 *
 * @param saved What [toString] said before Android started the screen again.
 * @param before The mode when it was opened again from Help, or null for the first start.
 */
class FirstStart(saved: String = "", before: Mode? = null) {
    /** [FIND] also comes after [HOW], for Wi-Fi and USB Tethering, if it isn't clear yet which PC to use. */
    enum class Step { FIND, HOW, WIFI, CABLE, OTHER, MIDI, BLUETOOTH }

    private val steps = mutableListOf(Step.FIND)
    private val before = before ?: Mode.entries.find { it.name == saved.split("|").getOrNull(2) }
    val isAgain get() = before != null

    /** The id of the PC that was found or picked. */
    var pc: String? = null
        private set

    var isOver = false
        private set
    private var isSkipped = false

    /** Not after going back, or it would go on again right away. */
    private var mayGoOn = true
    private var wasPlugged: Boolean? = null
    private var isPluggedNow = false

    /** What was there when [update] looked last, and since when. */
    private var found: Any? = null
    private var foundMs: Long? = null

    init {
        val parts = saved.split("|")
        val names = parts[0].split(",")
        val open = names.mapNotNull { name -> Step.entries.find { it.name == name } }
        val id = parts.getOrNull(1)?.ifEmpty { null }
        if (open.size == names.size && open.first() == Step.FIND && (id != null || Step.WIFI !in open)) {
            steps.clear()
            steps += open
            pc = id
        }
    }

    /** The one that's shown, or null if it's over. */
    val step: Step? get() = steps.last().takeIf { !isOver }

    /** Which one of the three it is for the user. */
    val number: Int
        get() = when {
            steps.last() == Step.HOW -> 2
            steps.size == 1 -> 1
            else -> 3
        }

    /** What the way that was chosen needs. Everything else works while it's automatic, unless the user had chosen something. */
    val mode: Mode
        get() {
            val last = steps.last()
            val isChosen = last != Step.HOW && steps.size > 1
            if (isSkipped || !isChosen) return before ?: Mode.AUTOMATIC
            val fits = when (last) {
                Step.CABLE, Step.OTHER -> before == Mode.WINUSB
                Step.WIFI, Step.FIND -> before == Mode.WIFI && Step.OTHER !in steps
                Step.BLUETOOTH -> before?.isBluetooth == true && Step.HOW in steps
                else -> false
            }
            return before?.takeIf { fits } ?: needed()
        }

    private fun needed() = when {
        steps.last() == Step.MIDI -> Mode.MIDI
        // Without the PC app, only DirectInput works.
        steps.last() == Step.BLUETOOTH -> if (Step.HOW in steps) Mode.BLUETOOTH else Mode.PLAIN
        Step.OTHER in steps && steps.last() != Step.OTHER -> Mode.TETHERING
        else -> Mode.AUTOMATIC
    }

    /**
     * Call this all the time.
     *
     * @param pcs The ids of those that can be paired with now.
     * @param isPlugged Whether the phone is plugged into a computer, or null if Android didn't say yet.
     * @param works Whether the PC gets the input. If it was opened again, only over the way of this step.
     */
    fun update(pcs: List<String>, isPlugged: Boolean?, works: Boolean, now: Long) {
        if (works && (!isAgain || step in WAYS)) isOver = true
        if (steps.last() != Step.FIND || isOver) return
        if (wasPlugged == null || isPlugged != true) {
            wasPlugged = isPlugged
            isPluggedNow = false
        } else if (wasPlugged == false) isPluggedNow = true
        // For Wi-Fi, the cable doesn't help.
        val new: Any? = pcs.ifEmpty { null } ?: true.takeIf { isPluggedNow && steps.size == 1 }
        if (new != found || foundMs == null) {
            found = new
            foundMs = now
        }
        if (new == null || !mayGoOn || pcs.size > 1 || now - (foundMs ?: now) < FOUND_MS) return
        if (pcs.isEmpty()) open(Step.HOW) else pick(pcs.single())
    }

    /** Whether no PC came for so long that the user may need a hint. */
    fun isLate(now: Long) = step == Step.FIND && found == null && foundMs.let { it != null && now - it >= LATE_MS }

    /** The user chose this PC. */
    fun pick(pc: String) {
        this.pc = pc
        open(if (Step.HOW in steps) Step.WIFI else Step.HOW)
    }

    fun open(step: Step) {
        steps += step
        mayGoOn = true
        found = null
        foundMs = null
    }

    /** @param pcs As in [update]. */
    fun useWifi(pcs: List<String>) = open(if (pc in pcs) Step.WIFI else Step.FIND)

    /** The PC only shows up on the cable once that's on. */
    fun useTethering() = open(Step.FIND)

    /** Returns false on the first step, so that Android decides what Back does. */
    fun back(): Boolean {
        if (steps.size == 1) return false
        steps.removeAt(steps.lastIndex)
        mayGoOn = false
        found = null
        foundMs = null
        return true
    }

    fun skip() {
        isSkipped = true
        isOver = true
    }

    override fun toString() = steps.joinToString(",") + "|" + pc.orEmpty() + "|" + before?.name.orEmpty()

    companion object {
        /** How long a PC is shown before this goes on by itself. */
        const val FOUND_MS = 1200L
        const val LATE_MS = 10_000L
        private val WAYS = setOf(Step.WIFI, Step.CABLE, Step.MIDI, Step.BLUETOOTH)

        /**
         * People who update know the app already.
         *
         * @param saved Whether the guide is still open, or null if that was never saved.
         */
        fun isWanted(saved: Boolean?, isNewInstall: Boolean, hasSettings: Boolean) = saved ?: (isNewInstall && !hasSettings)
    }
}
