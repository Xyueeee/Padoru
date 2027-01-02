package com.padoru.controller

import android.content.Context
import com.padoru.core.Help
import com.padoru.core.Page
import com.padoru.core.Topic

/** Shows [Help], which can be searched. */
class HelpPage(private val context: Context, private val onOpen: (Page) -> Unit, private val onGuide: () -> Unit) {

    /** What the user searches for. */
    var search = ""

    /** The question that's open. */
    var topic: String? = null

    /** The questions by group, or those that were searched for. */
    fun rows(): List<Row> {
        val found = Help.all.filter { it.isFound(search) }
        if (found.isEmpty()) return listOf(Row("none", text(R.string.help_none), isNote = true))
        val guide = Row("guide", text(R.string.help_guide), text(R.string.help_guide_about), R.drawable.ic_guide, iconColor = R.color.text, end = End.ARROW).onTap(onGuide)
        // The keyboard leaves no room for the groups.
        if (search.isNotBlank()) return found.map(::rowOf)
        return listOf(guide) + found.groupBy { it.group }.flatMap { (group, topics) -> listOf(Row(group, group, isHeader = true)) + topics.map(::rowOf) }
    }

    private fun rowOf(topic: Topic) = Row(topic, topic.question, end = End.ARROW).onTap {
        this.topic = topic.question
        onOpen(Page.ANSWER)
    }

    /** What the page with the answer is called. */
    val question get() = open?.question ?: text(R.string.help)

    private val open get() = Help.all.find { it.question == topic }

    fun answer(): List<Row> {
        val open = open ?: return emptyList()
        return listOfNotNull(
            Row("answer", open.answer, isNote = true, isText = true, hasIcons = true),
            open.how?.let { page -> Row("how", text(if (page == Page.NETWORK) R.string.network else R.string.show_how), end = End.ARROW).onTap { onOpen(page) } },
        )
    }

    private fun text(id: Int) = context.getString(id)
}
