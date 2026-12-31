package com.padoru.core

/** Searches the help in the same way as the PC app. */
object Search {
    /** Whether all words of [text] are in one of the [parts], in any order. */
    fun finds(text: String, vararg parts: String): Boolean {
        val all = parts.joinToString(" ").plain()
        return text.plain().split(" ").all { it in all }
    }

    /** Some keyboards type a curly apostrophe. */
    private fun String.plain() = replace('’', '\'').lowercase()
}
