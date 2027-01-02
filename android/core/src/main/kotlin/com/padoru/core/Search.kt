package com.padoru.core

/** What is searched in, by word. Finds the same as the PC app. */
class Search(title: String, answer: String) {
    private val title = words(title)
    private val answer = words(answer)

    /** Whether all words of [text] are in it, in any order. */
    fun finds(text: String) = split(text.replace("-", "")).all { asked ->
        // One or two letters start a word in nearly every answer, so there they have to be all of it.
        title.any { it.startsWith(asked) } || answer.any { if (asked.length > SHORT) it.startsWith(asked) else it == asked }
    }

    private companion object {
        const val SHORT = 2
        val BETWEEN = Regex("[^\\p{L}\\p{N}]+")

        val INSIDE = Regex("(?<=\\p{Ll})(?=\\p{Lu})")

        /** "Wi-Fi" and "WinUSB" are found as one word and as two. */
        fun words(text: String) = text.replace(INSIDE, "-").let { split(it + " " + it.replace("-", "")) }.toSet()

        /** Many people leave out the apostrophe, and some keyboards type a curly one. */
        fun split(text: String) = text.filter { it != '’' && it != '\'' }.lowercase().split(BETWEEN).filter { it.isNotEmpty() }
    }
}
