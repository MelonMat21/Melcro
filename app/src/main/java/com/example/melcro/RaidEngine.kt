package com.example.melcro

data class Counters(val section: Counter?, val enemies: Counter?)

/** What the screen between two stages shows. The names are as read, so they can contain mistakes. */
data class Offer(val card1: String, val card2: String, val nextStage: Boolean)

/** Ends the raid run and tells the user why. */
class Stuck(reason: String) : Exception(reason)

/** Everything the raid needs from the phone, so the rules below can be tested without one. */
interface Game {
    fun now(): Long
    suspend fun sleep(ms: Long)

    /** Returns once Roblox is in front and the macro isn't paused. */
    suspend fun awaitReady()
    suspend fun autoAttack(): Toggle
    suspend fun counters(): Counters
    suspend fun offer(): Offer

    /** True when the screen says the raid is won, false when it's lost, null while it's still going. */
    suspend fun won(): Boolean?

    /** Opens the results, which also claims the small chest, and starts the raid again. Throws [Stuck] if it can't. */
    suspend fun retry()

    /** Both throw [Stuck] if touches keep being blocked. */
    suspend fun tap(mark: Mark)
    suspend fun play(step: Step)

    /** False while the champions do no damage at all, null when that can't be read. */
    suspend fun hitting(): Boolean?

    /** Call this at the start of every stage and of the boss, where the game makes the camera look forward. */
    fun newArena()

    /**
     * Puts the character back at the start of the stage. The camera then always looks the same way, and [turn] is how
     * many degrees to the right of that the way forward is, for [play] to walk the right way.
     * Throws [Stuck] if that isn't possible.
     */
    suspend fun respawn(turn: Float)
}

sealed interface RaidState {
    data class InSection(val stage: Int, val section: Int) : RaidState
    data class PickingCard(val stage: Int) : RaidState

    /** The Next Stage button of [stage] is on the screen. */
    data class LeavingStage(val stage: Int) : RaidState
    data object AtBoss : RaidState
}

private enum class Fight { OVER, OUT_OF_REACH }

/** Plays one raid from its first section to the end of the boss fight. Every wait has a time limit. */
class RaidEngine(
    private val raid: Raid,
    private val path: (Int) -> List<Step>,
    private val cards: List<String>,
    private val game: Game,
    private val log: (String) -> Unit,
) {
    private val sections = raid.sections

    /** How long the macro has been paused or waiting for Roblox, in total. */
    private var paused = 0L

    /** Plays the raid again and again. Only ends by throwing [Stuck], or when it's cancelled. */
    suspend fun repeat(): Nothing {
        var won = 0
        var lost = 0
        var lostInARow = 0
        var problem: String? = null
        while (true) {
            val start = waitForRaid()
            val win = try {
                play(start)
            } catch (stuck: Stuck) {
                log(stuck.message!!)
                problem = stuck.message
                // The raid can only be started again once its time is up.
                confirm(BOSS_MS) { game.won() } ?: throw stuck
            }
            if (win) won++ else lost++
            lostInARow = if (win) 0 else lostInARow + 1
            if (win) problem = null
            log("Raids won: $won, lost: $lost")
            if (lostInARow == MAX_LOST) throw Stuck("Lost $MAX_LOST raids in a row" + problem?.let { ". Last problem: $it" }.orEmpty())
            game.retry()
        }
    }

    /** True when the raid was won. */
    private suspend fun play(start: RaidState): Boolean {
        var state = start
        while (state != RaidState.AtBoss) {
            state = when (state) {
                is RaidState.InSection -> playSection(state)
                is RaidState.PickingCard -> pickCard(state)
                is RaidState.LeavingStage -> leaveStage(state)
                RaidState.AtBoss -> break
            }
        }
        return fightBoss()
    }

    private suspend fun fightBoss(): Boolean {
        log("Waiting for the boss")
        confirm(STAGE_MS) { true.takeIf { game.counters().section?.total == 1 } } ?: throw Stuck("The boss did not appear")
        game.sleep(RAID_START_MS)
        log("Boss")
        game.newArena()
        walk(Raid.BOSS)
        var respawns = 0
        while (true) {
            log("Boss: fighting")
            val outOfReach = reachWatch()
            var won = false
            val end = confirm(BOSS_MS) {
                val result = game.won()
                if (result != null) {
                    won = result
                    return@confirm Fight.OVER
                }
                keepAttacking()
                Fight.OUT_OF_REACH.takeIf { respawns < RESPAWNS && outOfReach() }
            } ?: throw Stuck("The boss fight did not end")
            if (end == Fight.OVER) return won
            respawns++
            log("Boss: out of reach, trying again from the start ($respawns of $RESPAWNS)")
            awaitReady()
            game.respawn(raid.bossTurn.toFloat())
            walk(Raid.BOSS)
        }
    }

    private suspend fun waitForRaid(): RaidState {
        log("Waiting for the raid")
        // 1/1 is the boss of the raid before.
        val first = confirm(RAID_MS) { game.counters().section?.takeIf { it.value == 1 && (it.total != 1 || sections == 1) } }
            ?: throw Stuck("The section counter never showed 1. Press Start at the beginning of a raid.")
        if (first.total != null && first.total != sections) {
            log("The game says ${first.total} sections, but this raid is set to $sections")
        }
        log("In the raid")
        game.sleep(RAID_START_MS)
        return RaidState.InSection(1, 1)
    }

    private suspend fun playSection(at: RaidState.InSection): RaidState {
        val (stage, section) = at
        val name = "Stage $stage, section $section"
        log(name)
        awaitReady()
        if (section == 1) game.newArena()
        walk(section)
        log("$name: fighting")
        val start = game.now()
        var fewest = Int.MAX_VALUE
        var respawns = 0
        var outOfReach = reachWatch()
        while (true) {
            // Fewer enemies earn it more time. Gives their number, so that both looks have to see the same one.
            val fight = confirm<Any>(FIGHT_MS) {
                if (section == sections && cardsAreUp()) return@confirm Fight.OVER
                keepAttacking()
                val now = game.counters()
                val enemies = now.enemies?.value
                when {
                    section < sections && isCleared(now, section) -> Fight.OVER
                    enemies != null && enemies < fewest -> enemies
                    respawns < RESPAWNS && outOfReach() && !cardsMayBeUp(section) -> Fight.OUT_OF_REACH
                    else -> null
                }
            }
            if (fight == Fight.OVER) break
            if (fight is Int) {
                fewest = fight
                continue
            }
            if (game.won() != null) throw Stuck("$name: the raid ended")
            // On some phones the game covers its own enemy counter, so there only the damage shows that a fight goes on.
            if (fewest == Int.MAX_VALUE && game.now() - start < STAGE_TIME_MS && fight == null && game.hitting() == true) continue
            if (respawns < RESPAWNS && !cardsMayBeUp(section)) {
                respawns++
                log("$name: stuck, trying again from the start ($respawns of $RESPAWNS)")
                awaitReady()
                game.respawn(raid.stageTurn.toFloat())
                (1..section).forEach { walk(it) }
                outOfReach = reachWatch()
                continue
            }
            throw Stuck(
                "$name: nothing changed for ${FIGHT_MS / 1000} s. " +
                    (if (fewest == Int.MAX_VALUE) "The enemy counter could not be read." else "Enemies left: $fewest.") +
                    if (section == sections) " ${unrecognised(game.offer())}" else "",
            )
        }
        return if (section < sections) RaidState.InSection(stage, section + 1) else RaidState.PickingCard(stage)
    }

    /** Gives true once the champions have done no damage for [IDLE_MS], which never happens in a real fight. */
    private fun reachWatch(): suspend () -> Boolean {
        var since: Long? = null
        return {
            val hitting = game.hitting()
            if (hitting == true) since = null
            if (hitting == false && since == null) since = game.now() - paused
            hitting == false && game.now() - paused - since!! >= IDLE_MS
        }
    }

    private suspend fun walk(section: Int) {
        for (step in path(section)) {
            awaitReady()
            keepAttacking()
            game.play(step)
        }
    }

    /** Cards nobody knows look like a fight that never ends, but they darken the auto attack button. */
    private suspend fun cardsMayBeUp(section: Int) = section == sections && game.autoAttack() != Toggle.ON

    private fun isCleared(now: Counters, section: Int): Boolean {
        val shown = now.section?.value ?: return false
        return shown > section || (shown == section && now.enemies?.value == 0)
    }

    // The enemy counter alone can't end a stage, because it can read 0 before the last enemies appear.
    private suspend fun cardsAreUp() = game.offer().let { it.nextStage || best(it) != null }

    private suspend fun pickCard(at: RaidState.PickingCard): RaidState {
        var seen = Offer("", "", false)
        repeat(2) {
            val mark = confirm(CARD_MS) {
                seen = game.offer()
                // Without any card on the screen, the game has already moved on to the button.
                best(seen) ?: Mark.NEXT_STAGE.takeIf { seen.nextStage }
            } ?: throw Stuck(unrecognised(seen))
            if (mark != Mark.NEXT_STAGE) {
                log("Cards: ${shown(seen.card1)} | ${shown(seen.card2)}. Picking ${if (mark == Mark.CARD_1) 1 else 2}")
                game.tap(mark)
            }
            if (confirm(BUTTON_MS) { true.takeIf { game.offer().nextStage } } != null) {
                return RaidState.LeavingStage(at.stage)
            }
        }
        throw Stuck("Picked a card, but Next Stage did not appear")
    }

    /** The better known card. One that isn't on the list is only left alone, never chosen. */
    private fun best(offer: Offer): Mark? = listOf(Mark.CARD_1 to offer.card1, Mark.CARD_2 to offer.card2)
        .mapNotNull { (mark, read) -> matchName(read, cards)?.let { mark to cards.indexOf(it) } }
        .minByOrNull { it.second }?.first

    private fun unrecognised(offer: Offer) =
        "No card was recognised. The card boxes read \"${offer.card1}\" and \"${offer.card2}\"."

    private fun shown(read: String) = matchName(read, cards) ?: "\"$read\""

    private suspend fun leaveStage(at: RaidState.LeavingStage): RaidState {
        var gone = false
        repeat(3) {
            if (!gone) {
                awaitReady()
                game.tap(Mark.NEXT_STAGE)
                gone = confirm(BUTTON_MS) { true.takeIf { !game.offer().nextStage } } != null
            }
        }
        if (!gone) throw Stuck("Next Stage did not react")
        // shortcut: every raid seen so far has 3 stages, make it a setting if one differs.
        if (at.stage == STAGES) return RaidState.AtBoss
        log("Waiting for stage ${at.stage + 1}")
        confirm(STAGE_MS) { true.takeIf { game.counters().section?.value == 1 } }
            ?: throw Stuck("Stage ${at.stage + 1} did not start")
        return RaidState.InSection(at.stage + 1, 1)
    }

    /** The button is a toggle, so it's only pressed when two pictures clearly show it off. */
    private suspend fun keepAttacking() {
        if (game.autoAttack() != Toggle.OFF) return
        game.sleep(POLL_MS)
        awaitReady()
        // The card screen darkens the game, which makes ON look like OFF. New cards do that too, so any text counts.
        val offer = game.offer()
        if (offer.nextStage || best(offer) != null) return
        // The names above the champions can be in the same place, but unlike cards they leave "0 DPS" on the screen.
        val words = listOf(offer.card1, offer.card2).all { card -> card.count { it.isLetter() } > 2 }
        if (words && game.hitting() != false) return
        if (game.autoAttack() != Toggle.OFF) return
        log("Auto attack was off, turning it on")
        game.tap(Mark.AUTO_ATTACK)
        // Looking again before the button has changed would switch it straight back off.
        game.sleep(TOGGLE_MS)
    }

    private suspend fun awaitReady() {
        val from = game.now()
        game.awaitReady()
        paused += game.now() - from
    }

    /** What [look] gives twice in a row, or null after [ms]. Time spent paused doesn't count. */
    private suspend fun <T : Any> confirm(ms: Long, look: suspend () -> T?): T? {
        var left = ms
        var last: T? = null
        while (left > 0) {
            awaitReady()
            val start = game.now()
            val seen = look()
            if (seen != null && seen == last) return seen
            last = seen
            game.sleep(POLL_MS)
            left -= game.now() - start
        }
        // A slow phone may only manage one look in time, and what it saw still deserves the second one.
        if (last == null) return null
        awaitReady()
        return look().takeIf { it == last }
    }

    companion object {
        const val STAGES = 3
        private const val POLL_MS = 400L
        private const val TOGGLE_MS = 1_500L
        private const val RAID_MS = 120_000L
        private const val RAID_START_MS = 5_000L
        private const val FIGHT_MS = 45_000L
        private const val IDLE_MS = 7_000L
        private const val RESPAWNS = 6
        private const val MAX_LOST = 3

        // The game gives every stage and the boss 5 minutes.
        private const val STAGE_TIME_MS = 300_000L
        private const val BOSS_MS = 360_000L
        private const val CARD_MS = 30_000L
        private const val BUTTON_MS = 6_000L
        private const val STAGE_MS = 40_000L
    }
}
