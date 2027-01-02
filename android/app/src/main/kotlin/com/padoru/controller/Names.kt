package com.padoru.controller

import android.content.Context
import com.padoru.core.Action
import com.padoru.core.Button
import com.padoru.core.Dpad
import com.padoru.core.ExtraKey
import com.padoru.core.Profile
import java.util.Locale

/** What a button is called, as it's written on it if that's a word. [profile] has the names of the extra keys. */
fun Context.nameOf(action: Action, profile: Profile? = null): String = when (action) {
    is Action.Trigger -> if (action.left) "LT" else "RT"
    is Action.Stick -> getString(if (action.left) R.string.left_stick else R.string.right_stick)
    Action.DirectionPad -> getString(R.string.dpad)
    is Action.Extra -> (profile?.extra(action.number) ?: ExtraKey.new(action.number)).name
    Action.Turbo -> getString(R.string.turbo_button)
    is Action.Arrow -> getString(
        when (action.to) {
            Dpad.UP -> R.string.dpad_up
            Dpad.DOWN -> R.string.dpad_down
            Dpad.LEFT -> R.string.dpad_left
            else -> R.string.dpad_right
        },
    )
    is Action.Press -> when (action.button) {
        Button.BACK -> "View"
        Button.START -> "Menu"
        Button.GUIDE -> "Home"
        Button.LS -> "L3"
        Button.RS -> "R3"
        else -> action.button.name
    }
}

/** All of them pressed together, always in the same order. */
fun Context.nameOf(combination: Set<Action>, profile: Profile? = null): String =
    (Action.PRESSED.filter { it in combination } + combination.filterIsInstance<Action.Extra>()).joinToString(" + ") { nameOf(it, profile) }

fun seconds(ms: Int): String = String.format(Locale.ROOT, "%.2f", ms / 1000f)
