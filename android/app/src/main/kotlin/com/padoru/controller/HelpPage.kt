package com.padoru.controller

import android.content.Context
import com.padoru.core.Page
import com.padoru.core.Search

/** The questions and answers, in the same groups as in the PC app. */
class HelpPage(private val context: Context, private val onOpen: (Page) -> Unit, private val onGuide: () -> Unit) {

    /** @property how The page that shows it, or null if the answer says it all. */
    private enum class Topic(val group: Int, val question: Int, val answer: Int, val how: Page? = null) {
        WHICH(R.string.help_connecting, R.string.help_which, R.string.help_which_answer),
        ICONS(R.string.help_connecting, R.string.help_icons, R.string.help_icons_answer),
        FIND(R.string.help_connecting, R.string.help_find, R.string.help_find_answer),
        NETWORK(R.string.help_connecting, R.string.help_network, R.string.help_network_answer, Page.NETWORK),
        PAIR(R.string.help_connecting, R.string.help_pair, R.string.help_pair_answer),
        NO_APP(R.string.help_connecting, R.string.help_no_app, R.string.help_no_app_answer, Page.HELP_PAIR),
        BLUETOOTH(R.string.help_connecting, R.string.help_bluetooth, R.string.help_bluetooth_answer, Page.HELP_PAIR),
        LEAVES(R.string.help_connecting, R.string.help_leaves, R.string.help_leaves_answer),
        PLUG(R.string.help_cable, R.string.help_plug, R.string.help_plug_answer, Page.HELP_WINUSB),
        OPENS(R.string.help_cable, R.string.help_opens, R.string.help_opens_answer),
        MIDI(R.string.help_cable, R.string.help_midi, R.string.help_midi_answer),
        FILES(R.string.help_cable, R.string.help_files, R.string.help_files_answer),
        GAME(R.string.help_playing, R.string.help_game, R.string.help_game_answer),
        DELAY(R.string.help_playing, R.string.help_delay, R.string.help_delay_answer, Page.HELP_WINUSB),
        FRIENDS(R.string.help_playing, R.string.help_friends, R.string.help_friends_answer),
        PLAYER(R.string.help_playing, R.string.help_player, R.string.help_player_answer),
    }

    /** What the user searches for. */
    var search = ""

    /** The question that's open, by name, so that it can be saved. */
    var topic: String? = null

    /** The questions by group, or those that were searched for. */
    fun rows(): List<Row> {
        val found = Topic.entries.filter { Search.finds(search, text(it.group), text(it.question), text(it.answer)) }
        if (found.isEmpty()) return listOf(Row("none", text(R.string.help_none), isNote = true))
        val guide = Row("guide", text(R.string.help_guide), text(R.string.help_guide_about), R.drawable.ic_guide, iconColor = R.color.text, end = End.ARROW).onTap(onGuide)
        // The keyboard leaves no room for the groups.
        if (search.isNotBlank()) return found.map(::rowOf)
        return listOf(guide) + found.groupBy { it.group }.flatMap { (group, topics) -> listOf(Row(group, text(group), isNote = true)) + topics.map(::rowOf) }
    }

    private fun rowOf(topic: Topic) = Row(topic, text(topic.question), end = End.ARROW).onTap {
        this.topic = topic.name
        onOpen(Page.ANSWER)
    }

    /** What the page with the answer is called. */
    val question get() = open?.let { text(it.question) } ?: text(R.string.help)

    private val open get() = Topic.entries.find { it.name == topic }

    fun answer(): List<Row> {
        val open = open ?: return emptyList()
        return listOfNotNull(
            Row("answer", text(open.answer), isNote = true, isText = true),
            open.how?.let { page -> Row("how", text(if (page == Page.NETWORK) R.string.network else R.string.show_how), end = End.ARROW).onTap { onOpen(page) } },
        )
    }

    private fun text(id: Int) = context.getString(id)
}
