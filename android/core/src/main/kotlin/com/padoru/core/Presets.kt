package com.padoru.core

/** Ready-made layouts to start a profile from. */
object Presets {
    /** The one that everyone has at first. */
    val STANDARD = Profile(
        "standard", "Standard", Preset.STANDARD,
        listOf(
            bar(Action.Trigger(left = true), Anchor.LEFT, 17f),
            bar(Action.Press(Button.LB), Anchor.LEFT, 46f),
            bar(Action.Press(Button.RB), Anchor.RIGHT, 46f),
            bar(Action.Trigger(left = false), Anchor.RIGHT, 17f),
            round(Action.Stick(left = true), Anchor.LEFT, 28f, 46f, 18f),
            round(Action.DirectionPad, Anchor.LEFT, 54f, 80f, 16f),
            round(Action.Stick(left = false), Anchor.RIGHT, 54f, 80f, 16f),
            round(Action.Press(Button.Y), Anchor.RIGHT, 28f, 34f, 7.5f),
            round(Action.Press(Button.B), Anchor.RIGHT, 16f, 46f, 7.5f),
            round(Action.Press(Button.A), Anchor.RIGHT, 28f, 58f, 7.5f),
            round(Action.Press(Button.X), Anchor.RIGHT, 40f, 46f, 7.5f),
            round(Action.Press(Button.LS), Anchor.LEFT, 14f, 85f, 7f),
            round(Action.Press(Button.RS), Anchor.RIGHT, 14f, 85f, 7f),
            round(Action.Press(Button.BACK), Anchor.CENTER, -15f, 44f, 5f),
            round(Action.Press(Button.GUIDE), Anchor.CENTER, 0f, 44f, 6f),
            round(Action.Press(Button.START), Anchor.CENTER, 15f, 44f, 5f),
        ),
    )

    private fun bar(action: Action, anchor: Anchor, x: Float) = Item(action, Place(anchor, x, 12f, 13f, 7.5f, round = false))

    private fun round(action: Action, anchor: Anchor, x: Float, y: Float, radius: Float) = Item(action, Place(anchor, x, y, radius))
}
