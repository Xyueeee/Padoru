package com.padoru.core

/**
 * @property how The page that shows more, or null if the answer says it all.
 * @property words What people may search for that isn't in the text.
 */
data class Topic(val group: String, val question: String, val answer: String, val how: Page? = null, val words: String = "") {
    private val search by lazy { Search("$group $question $words", answer) }

    fun isFound(text: String) = search.finds(text)
}

/** The questions and answers, which are the same in both apps. help/Help.txt explains its format. */
object Help {
    /** An icon in an answer, by name. */
    val ICON = Regex("\\[(\\w+)]")

    val all: List<Topic> by lazy { read(Help::class.java.getResourceAsStream("/Help.txt")!!.use { it.reader().readText() }) }

    fun read(text: String): List<Topic> {
        val topics = mutableListOf<Topic>()
        var group = ""
        for (line in text.lines().map(String::trim)) {
            val last = topics.lastOrNull()
            when {
                line.startsWith("= ") -> group = line.drop(2)
                line.startsWith("? ") -> topics += Topic(group, line.drop(2), "")
                line.isEmpty() || last == null || line.startsWith("@pc ") -> Unit
                line.startsWith("@phone ") -> topics[topics.lastIndex] = last.copy(how = Page.valueOf(line.substringAfter(' ')))
                line.startsWith("@words ") -> topics[topics.lastIndex] = last.copy(words = line.substringAfter(' '))
                else -> topics[topics.lastIndex] = last.copy(answer = listOf(last.answer, line).filter { it.isNotEmpty() }.joinToString("\n"))
            }
        }
        return topics
    }
}
