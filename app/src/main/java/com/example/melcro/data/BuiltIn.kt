package com.example.melcro

import android.content.Context
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** The raids in the assets, with the directions measured in the game. */
val BUILT_IN = listOf(
    Raid(0, "Fire Clan", 3, stageTurn = 0, bossTurn = 0),
    Raid(0, "Ant Hive", 3, stageTurn = 90, bossTurn = 90),
    // Stages measured: after a respawn the camera lines up with the raid's start to 0.01 degrees.
    // shortcut: the boss turn is the default, measure it the same way if a boss respawn walks the wrong way.
    Raid(0, "Curse City", 3, stageTurn = 0),
)

/**
 * How many degrees right of the phone's camera at the start of a stage the recorded way forward is. The PC the paths
 * were recorded on starts with the camera turned a little differently. Raids the user made have none.
 */
fun startTurn(raid: Raid) = START_TURNS[raid.name] ?: 0

// Curse City: 4 degrees measured from the station wall missed the hole in section 2 to the right, 0 to the left.
private val START_TURNS = mapOf("Curse City" to 2)

// Curse City 1: section 2's first sidestep moved to the end of section 1, so section 2 starts at its passage.
private val PATH_VERSIONS = mapOf("Curse City" to 1)

fun builtInFile(part: Int) = if (part == Raid.BOSS) "boss.rec" else "raid_s$part.rec"

/** Where things are in Anime Champions X on a 2400 x 1080 phone. */
private val AREAS = mapOf(
    Mark.JOYSTICK to Area(0.08042f, 0.76667f, 0.16208f, 0.94815f),
    Mark.DASH to Area(0.84625f, 0.56944f, 0.92292f, 0.73981f),
    Mark.JUMP to Area(0.84625f, 0.77500f, 0.92292f, 0.94537f),
    Mark.AUTO_ATTACK to Area(0.64750f, 0.83056f, 0.69750f, 0.94167f),
    Mark.SECTION to Area(0.55695f, 0.07168f, 0.57472f, 0.09655f),
    Mark.DPS to Area(0.20417f, 0.17037f, 0.27500f, 0.22407f),
    Mark.CARD_1 to Area(0.31667f, 0.49815f, 0.48542f, 0.56667f),
    Mark.CARD_2 to Area(0.51667f, 0.49815f, 0.68542f, 0.56667f),
    Mark.NEXT_STAGE to Area(0.41667f, 0.29074f, 0.54583f, 0.33704f),
)
private const val SHAPE = 2400f / 1080

/** Sets up a new install, so that raids can run right away. Anything the user already has is left alone. */
fun addBuiltIn(context: Context, raids: RaidStore, store: Store) {
    // A raid added in an update reaches existing installs too, but one the user deleted doesn't come back.
    val isNew = raids.isNew
    val names = raids.raids().map { it.name }
    for (raid in BUILT_IN) {
        // Paths changed in an update replace the saved ones once.
        // shortcut: this also replaces edits the user made to that raid's paths, ask first if raids get edited often.
        val version = PATH_VERSIONS[raid.name] ?: 0
        val saved = raids.raids().firstOrNull { it.name == raid.name }
        if (saved != null && raids.pathVersion(raid.name) < version) {
            for (part in raid.parts) {
                val step = context.assets.open("raids/${raid.name}/${builtInFile(part)}").use { parseRecording(it.reader().readText()) }
                raids.setPath(saved, part, listOf(step))
            }
        }
        raids.setPathVersion(raid.name, version)
        // A turn measured after the raid was added replaces the guess it came with, but never the user's own.
        raids.raids().firstOrNull { it.name == raid.name }?.let { saved ->
            val guess = Raid(0, "", 1)
            if (saved.stageTurn == guess.stageTurn && saved.bossTurn == guess.bossTurn && raid.stageTurn != guess.stageTurn) {
                raids.save(saved.copy(stageTurn = raid.stageTurn, bossTurn = raid.bossTurn))
            }
        }
        if (!raids.firstOffer(raid.name) || (!isNew && raid.name in names)) continue
        val recordings = raid.parts.associateWith { part ->
            val file = context.assets.open("raids/${raid.name}/${builtInFile(part)}")
            parseRecording(file.use { it.reader().readText() })
        }
        raids.save(raid.copy(id = raids.import(recordings).id))
    }
    // On another shape the game puts things elsewhere, so there Melcro has to ask for a calibration.
    val screen = context.displaySize()
    val shape = max(screen.width, screen.height) / min(screen.width, screen.height)
    if (store.isNew && abs(shape - SHAPE) < 0.03f) {
        for ((mark, area) in AREAS) store.setArea(mark, area)
        for (state in listOf(Toggle.ON, Toggle.OFF)) {
            context.assets.open("references/$state.png").use { store.setReference(state, it) }
        }
    }
}
