package com.padoru.core

/**
 * What tells one network from another. Android only gives apps its name with the location permission, so two networks can
 * look the same here.
 *
 * @property address Its router's address and size, such as 192.168.0.1/24. Many networks have the same one.
 * @property routers The router's own IPv6 addresses, which hardly any other has. Not every network has them, or at once.
 */
data class NetworkPrint(val address: String, val routers: Set<String> = emptySet(), val security: Security = Security.UNKNOWN) {
    /** Whether it has a password. [UNKNOWN] before Android 12, or without Wi-Fi. */
    enum class Security { UNKNOWN, OPEN, CLOSED }
}

/**
 * Remembers on which networks this phone may use Wi-Fi. On any other one it sends nothing at all.
 *
 * @param saved What [save] got last.
 */
class NetworkBook(saved: String = "", private val save: (String) -> Unit) {
    enum class Trust(val mayTalk: Boolean) {
        /** This phone's own network, such as its hotspot. */
        OWN(true),

        /** The user allowed or refused it. */
        YES(true), NO(false),

        /** The user has to be asked. */
        NEW(false),

        /** Just joined, so not everything is known yet. */
        UNSURE(false),
    }

    private class Answer(var print: NetworkPrint, val isAllowed: Boolean)

    /** For as long as the phone stays on one network. */
    private class Stay(var print: NetworkPrint?, val sinceMs: Long) {
        var lastMs = sinceMs
        var answer: Answer? = null
    }

    private val answers = saved.lines().mapNotNull(::read).toMutableList()
    private val stays = HashMap<String, Stay>()

    /**
     * Call this again and again while it matters.
     *
     * @param name Stands for this stay on the network, so the same one can get another name later.
     * @param print Null if this phone didn't join it, but makes it.
     */
    fun judge(name: String, print: NetworkPrint?, nowMs: Long): Trust {
        stays.values.removeAll { nowMs - it.lastMs > GAP_MS }
        val stay = stays[name]?.takeIf { mayBeSame(it.print, print) } ?: Stay(print, nowMs).also { stays[name] = it }
        stay.lastMs = nowMs
        val isSettled = nowMs - stay.sinceMs >= SETTLE_MS
        if (print == null) return if (isSettled) Trust.OWN else Trust.UNSURE
        stay.print = print.copy(routers = print.routers + stay.print?.routers.orEmpty())
        val answer = stay.answer?.takeIf { it in answers } ?: answers.lastOrNull { isSame(it.print, print) }
        if (answer == null) return if (isSettled) Trust.NEW else Trust.UNSURE
        stay.answer = answer
        learn(answer, print)
        return if (answer.isAllowed) Trust.YES else Trust.NO
    }

    fun answer(name: String, print: NetworkPrint, isAllowed: Boolean) {
        val answer = Answer(print, isAllowed)
        val stay = stays[name]?.takeIf { mayBeSame(it.print, print) }
        answers.removeAll { it === stay?.answer || isSame(it.print, print) }
        answers += answer
        if (answers.size > MAX) answers.removeAt(0)
        stay?.answer = answer
        write()
    }

    /** A router can show up late, or be replaced by another one while the phone stays. */
    private fun learn(answer: Answer, print: NetworkPrint) {
        val known = answer.print
        val new = known.copy(
            routers = if (known.routers.containsAll(print.routers)) known.routers else (known.routers + print.routers).toList().takeLast(MAX_ROUTERS).toSet(),
            security = if (known.security == NetworkPrint.Security.UNKNOWN) print.security else known.security,
        )
        if (new == known) return
        answer.print = new
        write()
    }

    private fun isSame(known: NetworkPrint, now: NetworkPrint) = mayBeSame(known, now) && known.routers.isEmpty() == now.routers.isEmpty()

    /** Whether nothing says that these are two networks. That's enough while the phone stays connected. */
    private fun mayBeSame(a: NetworkPrint?, b: NetworkPrint?): Boolean {
        if (a == null || b == null) return a == b
        val isSecurityFine = a.security == b.security || NetworkPrint.Security.UNKNOWN in setOf(a.security, b.security)
        return a.address == b.address && isSecurityFine && (a.routers.isEmpty() || b.routers.isEmpty() || a.routers.any { it in b.routers })
    }

    private fun write() = save(
        answers.joinToString("\n") { (listOf(if (it.isAllowed) "yes" else "no", it.print.security, it.print.address) + it.print.routers).joinToString(" ") },
    )

    private fun read(line: String): Answer? {
        val parts = line.split(" ")
        val security = NetworkPrint.Security.entries.find { it.name == parts.getOrNull(1) }
        if (parts.size < 3 || parts[0] != "yes" && parts[0] != "no" || security == null) return null
        return Answer(NetworkPrint(parts[2], parts.drop(3).toSet(), security), parts[0] == "yes")
    }

    companion object {
        /** How long a network may take to show its router. */
        const val SETTLE_MS = 3_000L

        const val MAX = 50
        private const val MAX_ROUTERS = 8

        /** The PC is heard several times a second, but not always. */
        private const val GAP_MS = 5_000L
    }
}
