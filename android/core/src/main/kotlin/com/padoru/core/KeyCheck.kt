package com.padoru.core

/**
 * Notices that the PC has another key for this phone than the phone has for the PC, for example as one of them missed the end
 * of pairing. The PC then answers, but never in a way that counts, so both would wait forever.
 *
 * Anyone on the network can fake such an answer, so this is only a hint: the phone keeps its key until it has a new one.
 */
class KeyCheck {
    private var strange = 0

    /** Whether the PC's key is another one. Not at the first answer, which can still be for the connection before. */
    val isWrong: Boolean get() = strange >= LIMIT

    /** The PC welcomed this phone, but not with a key that it knows. */
    fun heardStrange() {
        if (strange < LIMIT) strange++
    }

    /** Whether this phone asked the PC anything since [reset]. Until then, what it answers was meant for the attempt before. */
    var mayAnswer = false
        private set

    fun asked() {
        mayAnswer = true
    }

    fun reset() {
        strange = 0
        mayAnswer = false
    }

    /** What to tell the PC. Once the user picked it again, saying no makes it ask for a new code. */
    fun saysKey(hasKey: Boolean, mayPair: Boolean): Boolean = hasKey && !(isWrong && mayPair)

    companion object {
        private const val LIMIT = 3

        /**
         * Whether pairing goes on after the app was left, which plugging in the cable can do too. Without a saved key there's
         * nothing that someone on the network could replace. With one, only a code that was already shown counts.
         */
        fun mayGoOn(mayPair: Boolean, hasCode: Boolean, hasKey: Boolean): Boolean = hasCode || mayPair && !hasKey
    }
}
