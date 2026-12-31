package com.padoru.core

/** Counts how often the user picked a PC. What was found out before the last time is old news. Safe to call from any thread. */
class Tries {
    @Volatile
    var current = 0
        private set

    @Synchronized
    fun next(): Int = ++current

    fun isCurrent(number: Int) = number == current
}
