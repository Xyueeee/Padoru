package com.padoru.core

/** Ready-made layouts to start a profile from. */
object Presets {
    private const val ON_TABLETS = 0.65f

    /** The groups that everyone knows from real controllers. Their numbers are from 1. */
    private val together = listOf(
        "Action buttons" to setOf(Action.Press(Button.A), Action.Press(Button.B), Action.Press(Button.X), Action.Press(Button.Y)),
        "Left shoulder" to setOf(Action.Press(Button.LB), Action.Trigger(left = true)),
        "Right shoulder" to setOf(Action.Press(Button.RB), Action.Trigger(left = false)),
        "Menu buttons" to setOf(Action.Press(Button.BACK), Action.Press(Button.GUIDE), Action.Press(Button.START)),
    )

    /** In templates they're apart. */
    private val DIRECTIONS = "Direction buttons" to Action.ARROWS.toSet()

    /** Those that can be added as a whole. */
    val GROUPS: List<List<Action>> = listOf(
        listOf(Button.Y, Button.B, Button.A, Button.X).map { Action.Press(it) }, Action.ARROWS,
        listOf(Action.Trigger(left = true), Action.Press(Button.LB)), listOf(Action.Press(Button.RB), Action.Trigger(left = false)),
        listOf(Button.BACK, Button.GUIDE, Button.START).map { Action.Press(it) },
    )

    /** The [Item.groups] it has until the user makes other ones. */
    fun groupsOf(action: Action) = together.indices.filter { action in together[it].second }.map { it + 1 }

    /** What a group of exactly these is called. Null if it's none of the usual ones. */
    fun nameOf(actions: List<Action>) = (together + DIRECTIONS).find { (_, all) -> all.size == actions.size && all.containsAll(actions) }?.first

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
        ) + between(44f),
    ).withGroupNames()

    // Each template also shows something that the editor can do, if it suits what it's for. Standard is plain, as everyone starts with it.
    private const val RED = 0xFFE53935.toInt()
    private const val GREEN = 0xFF43A047.toInt()
    private const val BLUE = 0xFF1E88E5.toInt()

    private fun Item.filled(color: Int) = copy(look = Look(fill = color))

    /** As on an Xbox controller, with tall triggers that can be pulled. */
    private val CONTROLLER = Profile(
        "controller", "Xbox style", Preset.CONTROLLER,
        listOf(
            pull(Action.Trigger(left = true), Anchor.LEFT, 17f, 16f, 10f, 13f, Corners.TOP),
            box(Action.Press(Button.LB), Anchor.LEFT, 45.5f, 21f, 14f, 8f),
            box(Action.Press(Button.RB), Anchor.RIGHT, 45.5f, 21f, 14f, 8f),
            pull(Action.Trigger(left = false), Anchor.RIGHT, 17f, 16f, 10f, 13f, Corners.TOP),
            round(Action.Stick(left = true), Anchor.LEFT, 27f, 58f, 17f),
            round(Action.DirectionPad, Anchor.LEFT, 62f, 79f, 15f),
            round(Action.Stick(left = false), Anchor.RIGHT, 62f, 79f, 15f),
            round(Action.Press(Button.Y), Anchor.RIGHT, 27f, 46f, 7.5f),
            round(Action.Press(Button.B), Anchor.RIGHT, 15f, 58f, 7.5f),
            round(Action.Press(Button.A), Anchor.RIGHT, 27f, 70f, 7.5f),
            round(Action.Press(Button.X), Anchor.RIGHT, 39f, 58f, 7.5f),
            round(Action.Press(Button.LS), Anchor.LEFT, 11f, 90f, 6.5f),
            round(Action.Press(Button.RS), Anchor.RIGHT, 11f, 90f, 6.5f),
        ) + between(56f),
        look = Style.SOLID_XBOX.look.copy(pressed = Look.XBOX),
    )

    /** Like the large controllers for fighting games: punches above, kicks below, and a joystick for the D-pad. */
    private val FIGHTING = Profile(
        "fighting", "Fighting", Preset.FIGHTING,
        listOf(
            round(Action.DirectionPad, Anchor.LEFT, 29f, 62f, 24f).copy(steering = Steering.STICK, look = Look(fill = RED, base = 0xFF1A1A1E.toInt())),
            round(Action.Press(Button.X), Anchor.RIGHT, 72f, 54f, 9.5f).filled(RED),
            round(Action.Press(Button.Y), Anchor.RIGHT, 52f, 48f, 9.5f).filled(RED),
            round(Action.Press(Button.RB), Anchor.RIGHT, 32f, 48f, 9.5f).filled(RED),
            round(Action.Press(Button.LB), Anchor.RIGHT, 12f, 52f, 9.5f).filled(RED),
            round(Action.Press(Button.A), Anchor.RIGHT, 72f, 76f, 9.5f).filled(BLUE),
            round(Action.Press(Button.B), Anchor.RIGHT, 52f, 70f, 9.5f).filled(BLUE),
            round(Action.Trigger(left = false), Anchor.RIGHT, 32f, 70f, 9.5f).filled(BLUE),
            round(Action.Trigger(left = true), Anchor.RIGHT, 12f, 74f, 9.5f).filled(BLUE),
            round(Action.Press(Button.BACK), Anchor.LEFT, 12f, 12f, 5f),
            round(Action.Press(Button.GUIDE), Anchor.LEFT, 27f, 12f, 6f),
            round(Action.Press(Button.START), Anchor.LEFT, 42f, 12f, 5f),
        ),
        look = Style.SOLID.look, lightsStyle = LightsStyle.DOT,
    )

    /** The same with four large buttons in place of the joystick. As on real ones, up is below, for the thumb. */
    private val LEVERLESS = Profile(
        "leverless", "Leverless", Preset.LEVERLESS,
        listOf(
            round(Action.Arrow(Dpad.LEFT), Anchor.LEFT, 13f, 50f, 9.5f),
            round(Action.Arrow(Dpad.DOWN), Anchor.LEFT, 34f, 46f, 9.5f),
            round(Action.Arrow(Dpad.RIGHT), Anchor.LEFT, 55f, 52f, 9.5f),
            round(Action.Arrow(Dpad.UP), Anchor.LEFT, 48f, 80f, 11.5f).filled(RED),
        ) + FIGHTING.items.filter { it.action != Action.DirectionPad },
        look = FIGHTING.look, lightsStyle = FIGHTING.lightsStyle,
    )

    /** Like a PlayStation controller: standard with the left stick and the D-pad swapped. */
    private val SIDE_BY_SIDE = Profile("sidebyside", "PlayStation style", Preset.SIDE_BY_SIDE, STANDARD.items.map { item ->
        when (item.action) {
            Action.DirectionPad -> round(item.action, Anchor.LEFT, 28f, 46f, 16f)
            Action.Stick(left = true) -> round(item.action, Anchor.LEFT, 54f, 80f, 16f)
            else -> item
        }
    }, look = Style.PLAYSTATION.look.copy(pressed = Look.PLAYSTATION))

    /** What's needed while aiming is around the right stick: fire outside, aim above, jump below. */
    private val SHOOTER = Profile(
        "shooter", "Shooter", Preset.SHOOTER,
        listOf(
            bar(Action.Press(Button.LB), Anchor.LEFT, 17f),
            bar(Action.Press(Button.RB), Anchor.RIGHT, 17f),
            round(Action.Stick(left = true), Anchor.LEFT, 30f, 62f, 20f),
            round(Action.Press(Button.LS), Anchor.LEFT, 56f, 42f, 8f),
            round(Action.DirectionPad, Anchor.LEFT, 56f, 84f, 12f),
            round(Action.Stick(left = false), Anchor.RIGHT, 46f, 70f, 20f),
            round(Action.Trigger(left = false), Anchor.RIGHT, 14f, 52f, 12f).filled(RED).copy(press = Strength.STRONG),
            round(Action.Trigger(left = true), Anchor.RIGHT, 36f, 33f, 10f),
            round(Action.Press(Button.A), Anchor.RIGHT, 11f, 76f, 8.5f),
            round(Action.Press(Button.RS), Anchor.RIGHT, 22f, 92f, 7f),
            round(Action.Press(Button.B), Anchor.RIGHT, 15f, 29f, 8f),
            round(Action.Press(Button.X), Anchor.RIGHT, 52.5f, 42f, 8f),
            round(Action.Press(Button.Y), Anchor.RIGHT, 72f, 47f, 8f),
        ).map { it.copy(groups = emptyList()) } + between(92f),
        look = Style.TESTER.look, lightsStyle = LightsStyle.USED,
    )

    /** One thumb steers, the other one has the pedals, and everything else is around those. */
    private val RACING = Profile(
        "racing", "Racing", Preset.RACING,
        listOf(
            bar(Action.Press(Button.LB), Anchor.LEFT, 17f),
            bar(Action.Press(Button.RB), Anchor.RIGHT, 17f),
            round(Action.Stick(left = true), Anchor.LEFT, 32f, 62f, 24f),
            round(Action.DirectionPad, Anchor.LEFT, 66f, 84f, 12f),
            pull(Action.Trigger(left = false), Anchor.RIGHT, 28f, 68f, 13f, 19.5f, Corners.SMALL).copy(look = Look(letters = Letters.OWN, text = "GAS", fill = GREEN)),
            pull(Action.Trigger(left = true), Anchor.RIGHT, 59f, 75f, 11f, 13f, Corners.SMALL).copy(look = Look(letters = Letters.OWN, text = "STOP", fill = RED)),
            round(Action.Press(Button.A), Anchor.RIGHT, 58f, 48f, 8f),
            round(Action.Press(Button.B), Anchor.RIGHT, 43f, 33f, 8f),
            round(Action.Press(Button.X), Anchor.RIGHT, 24f, 34f, 8f),
            round(Action.Press(Button.Y), Anchor.RIGHT, 9f, 40f, 7.5f),
        ).map { it.copy(groups = emptyList()) } + between(44f),
        look = Style.OUTLINE.look.copy(ground = Look.BLACK),
    )

    /** Like the later Sega controllers: two rows of three, in the same order as on an arcade stick. */
    private val SIX_BUTTONS = Profile(
        "sixbuttons", "Six buttons", Preset.SIX_BUTTONS,
        listOf(
            box(Action.Press(Button.LB), Anchor.LEFT, 30f, 14f, 22f, 8f),
            box(Action.Trigger(left = true), Anchor.RIGHT, 30f, 14f, 22f, 8f),
            round(Action.DirectionPad, Anchor.LEFT, 33f, 62f, 24f),
            round(Action.Press(Button.X), Anchor.RIGHT, 58f, 52f, 10f),
            round(Action.Press(Button.Y), Anchor.RIGHT, 36f, 46f, 10f),
            round(Action.Press(Button.RB), Anchor.RIGHT, 14f, 46f, 10f),
            round(Action.Press(Button.A), Anchor.RIGHT, 58f, 76f, 10f),
            round(Action.Press(Button.B), Anchor.RIGHT, 36f, 70f, 10f),
            round(Action.Trigger(left = false), Anchor.RIGHT, 14f, 70f, 10f),
        ).map { it.copy(groups = if (it.place.round && it.action != Action.DirectionPad) listOf(1) else emptyList()) } + between(44f),
        groupNames = mapOf(1 to "Action buttons"), look = Style.SOLID.look.copy(ground = 0xFF26262B.toInt()),
    )

    /** Like the controllers before there were sticks. */
    private val RETRO = Profile(
        "retro", "Retro", Preset.RETRO,
        listOf(
            box(Action.Press(Button.LB), Anchor.LEFT, 30f, 14f, 24f, 9f),
            box(Action.Press(Button.RB), Anchor.RIGHT, 30f, 14f, 24f, 9f),
            round(Action.DirectionPad, Anchor.LEFT, 33f, 60f, 23f),
            round(Action.Press(Button.Y), Anchor.RIGHT, 33f, 45f, 10f),
            round(Action.Press(Button.B), Anchor.RIGHT, 18f, 60f, 10f),
            round(Action.Press(Button.A), Anchor.RIGHT, 33f, 75f, 10f),
            round(Action.Press(Button.X), Anchor.RIGHT, 48f, 60f, 10f),
            round(Action.Press(Button.BACK), Anchor.CENTER, -10f, 60f, 6f),
            round(Action.Press(Button.START), Anchor.CENTER, 10f, 60f, 6f),
            round(Action.Turbo, Anchor.CENTER, 0f, 78f, 6f),
        ),
        groupNames = mapOf(4 to "Menu buttons"), lightsStyle = LightsStyle.DOTS,
        look = Look(Design.SOLID, Letters.NINTENDO, fill = Look.NINTENDO, ground = 0xFFD8D6DE.toInt()),
    )

    /** For those who want to place everything themselves. */
    private val EMPTY = Profile("empty", "Empty", Preset.EMPTY, emptyList())

    /** Standard's keys as large as on a phone, near the lower corners, where the thumbs of both hands are. */
    private val TABLET = Profile("tablet", "Tablet", Preset.TABLET, STANDARD.items.map { item ->
        val place = item.place
        val isBetween = place.anchor == Anchor.CENTER
        item.copy(place = place.copy(
            x = place.x * ON_TABLETS,
            y = if (isBetween) 92f else Profile.HEIGHT - (Profile.HEIGHT - place.y) * ON_TABLETS,
            halfWidth = place.halfWidth * ON_TABLETS,
            halfHeight = place.halfHeight * ON_TABLETS,
        ))
    })

    /** The ready-made profile for it. */
    fun of(preset: Preset): Profile = when (preset) {
        Preset.EMPTY -> EMPTY
        Preset.STANDARD -> STANDARD
        Preset.CONTROLLER -> CONTROLLER
        Preset.SIDE_BY_SIDE -> SIDE_BY_SIDE
        Preset.SHOOTER -> SHOOTER
        Preset.RACING -> RACING
        Preset.FIGHTING -> FIGHTING
        Preset.LEVERLESS -> LEVERLESS
        Preset.SIX_BUTTONS -> SIX_BUTTONS
        Preset.RETRO -> RETRO
        Preset.TABLET -> TABLET
    }.withGroupNames()

    /** How one looks that's added to another layout. */
    fun usual(action: Action): Item = STANDARD.items.find { it.action == action } ?: when (action) {
        // Around where the D-pad is.
        is Action.Arrow -> round(action, Anchor.LEFT, 54f + action.to.x * 15, 80f + action.to.y * 12, 7f)
        // Like View and Menu, as it's only tapped now and then.
        Action.Turbo -> round(action, Anchor.CENTER, 0f, 58f, 5f)
        else -> round(action, Anchor.RIGHT, 28f, 34f, 7.5f)
    }

    /** View, Home and Menu, side by side in the middle. */
    private fun between(y: Float) = listOf(
        round(Action.Press(Button.BACK), Anchor.CENTER, -15f, y, 5f),
        round(Action.Press(Button.GUIDE), Anchor.CENTER, 0f, y, 6f),
        round(Action.Press(Button.START), Anchor.CENTER, 15f, y, 5f),
    )

    private fun bar(action: Action, anchor: Anchor, x: Float) = box(action, anchor, x, 12f, 13f, 7.5f)

    private fun box(action: Action, anchor: Anchor, x: Float, y: Float, halfWidth: Float, halfHeight: Float) =
        Item(action, Place(anchor, x, y, halfWidth, halfHeight, round = false), groups = groupsOf(action))

    /** A linear trigger that's full at its top. */
    private fun pull(action: Action, anchor: Anchor, x: Float, y: Float, halfWidth: Float, halfHeight: Float, corners: Corners) =
        box(action, anchor, x, y, halfWidth, halfHeight).let { it.copy(full = Edge.TOP, place = it.place.copy(corners = corners)) }

    private fun round(action: Action, anchor: Anchor, x: Float, y: Float, radius: Float) = Item(action, Place(anchor, x, y, radius), groups = groupsOf(action))
}
