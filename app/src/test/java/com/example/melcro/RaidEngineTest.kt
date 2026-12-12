package com.example.melcro

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Plays whole raids against a pretend game with its own clock, so minutes of waiting take no time. */
class RaidEngineTest {
    private open class FakeGame : Game {
        var time = 0L
        val taps = mutableListOf<Mark>()
        val walks = mutableListOf<Pair<Int, Long>>()
        var stage = 1
        var section = 1
        var enemies = 3
        var between = false
        var picked = false
        var left = false
        var attacking = true
        var card1 = "Mend"
        var card2 = "Giant Stayer"

        override fun now() = time
        override suspend fun sleep(ms: Long) {
            time += ms
            check(time < 4 * 3_600_000) { "still going after four hours" }
            if (attacking && !between && enemies > 0) enemies--
            if (enemies == 0 && section == SECTIONS && !left) between = true
        }
        override suspend fun awaitReady() = Unit
        override suspend fun autoAttack() = if (attacking && !between) Toggle.ON else Toggle.OFF // The cards darken it.
        override suspend fun counters() =
            if (left) Counters(Counter(1, 1), Counter(5)) else Counters(Counter(section, SECTIONS), Counter(enemies))
        var bossWalks = 0
        override suspend fun won(): Boolean? = if (bossWalks > 0) true else null
        override suspend fun retry(): Unit = throw Retried()
        override suspend fun offer() =
            if (between) Offer(if (picked) "" else card1, if (picked) "" else card2, picked) else NOTHING
        override suspend fun tap(mark: Mark) {
            taps += mark
            when (mark) {
                Mark.AUTO_ATTACK -> {
                    assertFalse("tapped behind the cards", between)
                    attacking = !attacking
                }
                Mark.CARD_1, Mark.CARD_2 -> picked = true
                Mark.NEXT_STAGE -> if (stage == RaidEngine.STAGES) {
                    left = true
                    between = false
                } else {
                    stage++
                    section = 1
                    enemies = 3
                    between = false
                    picked = false
                    attacking = false // As in the real game.
                }
                else -> fail("unexpected tap on $mark")
            }
        }
        var respawns = 0
        override suspend fun respawn(turn: Float) { respawns++ }
        override suspend fun hitting(): Boolean? = true
        var arenas = 0
        override fun newArena(turn: Float) {
            assertTrue("not at the start of a stage", left || section == 1)
            arenas++
        }
        override suspend fun play(step: Step) {
            val ms = (step as Step.Move).ms
            if (ms.toInt() == Raid.BOSS) {
                assertTrue("not at the boss yet", left)
                bossWalks++
                return
            }
            walks += stage to ms
            if (ms > 1) {
                section++
                enemies = 3
            }
        }
    }

    private class Retried : Exception()

    private val log = mutableListOf<String>()

    private fun repeat(game: Game): Unit = runBlocking {
        RaidEngine(Raid(1, "Test", SECTIONS), { listOf(Step.Move(0f, it.toLong())) }, DEFAULT_CARDS, game) { log += it }.repeat()
    }

    /** One raid, up to the moment it would be started again. */
    private fun run(game: Game) {
        try {
            repeat(game)
        } catch (_: Retried) {
        }
    }

    private fun stuck(game: Game): String {
        try {
            run(game)
        } catch (stuck: Stuck) {
            return stuck.message!!
        }
        throw AssertionError("should have stopped")
    }

    @Test
    fun playsEveryStageUpToTheBoss() {
        val game = FakeGame()
        run(game)
        assertEquals("Raids won: 1, lost: 0", log.last())
        assertEquals(1, game.bossWalks)
        assertEquals("the stages and the boss", RaidEngine.STAGES + 1, game.arenas)
        assertEquals((1..3).flatMap { stage -> (1..SECTIONS).map { stage to it.toLong() } }, game.walks)
        assertEquals(
            listOf(
                Mark.CARD_2, Mark.NEXT_STAGE, Mark.AUTO_ATTACK,
                Mark.CARD_2, Mark.NEXT_STAGE, Mark.AUTO_ATTACK,
                Mark.CARD_2, Mark.NEXT_STAGE,
            ),
            game.taps,
        )
    }

    @Test
    fun aLostBossFightIsNotAWin() {
        val game = object : FakeGame() {
            override suspend fun won() = false.takeIf { time > 5 * 60_000 }
        }
        run(game)
        assertEquals("Raids won: 0, lost: 1", log.last())
    }

    @Test
    fun keepsPlayingAndStopsAfterThreeLossesInARow() {
        val results = listOf(false, false, true, false, false, false)
        var raid = 0
        val game = object : FakeGame() {
            override suspend fun won() = if (bossWalks > 0) results[raid] else null
            override suspend fun retry() {
                raid++
                stage = 1
                section = 1
                enemies = 3
                bossWalks = 0
                left = false
                picked = false
                attacking = true
            }
        }
        assertEquals("Lost 3 raids in a row", stuck(game))
        assertEquals("Raids won: 1, lost: 5", log.last())
    }

    @Test
    fun aStuckRaidIsStartedAgainWhenItsTimeIsUp() {
        val game = object : FakeGame() {
            override suspend fun counters() = Counters(Counter(1, SECTIONS), Counter(3))
            override suspend fun won() = false.takeIf { time > 5 * 60_000 }
        }
        run(game)
        assertEquals("Raids won: 0, lost: 1", log.last())
    }

    @Test
    fun aBossFightWithoutAnEndStops() {
        val game = object : FakeGame() {
            override suspend fun won() = null
        }
        assertEquals("The boss fight did not end", stuck(game))
    }

    @Test
    fun unknownNeverTapsAutoAttack() {
        val game = object : FakeGame() {
            override suspend fun autoAttack() = Toggle.UNKNOWN
        }
        game.attacking = false
        stuck(game)
        assertTrue(game.taps.isEmpty())
    }

    @Test
    fun oneOffReadingIsNotEnough() {
        var reads = 0
        val game = object : FakeGame() {
            override suspend fun autoAttack() = if (reads++ % 2 == 0) Toggle.OFF else Toggle.UNKNOWN
            override suspend fun tap(mark: Mark) {
                assertFalse(mark == Mark.AUTO_ATTACK)
                super.tap(mark)
                attacking = true
            }
        }
        run(game)
    }

    @Test
    fun oneWrongCountDoesNotEndASection() {
        var reads = 0
        val game = object : FakeGame() {
            override suspend fun sleep(ms: Long) { time += ms }
            override suspend fun counters() =
                Counters(Counter(1), if (reads++ % 2 == 0) Counter(0) else null)
        }
        assertTrue(stuck(game).startsWith("Stage 1, section 1: nothing changed for 45 s"))
        assertEquals(6, game.respawns)
        assertEquals(7, game.walks.size)
    }

    @Test
    fun respawnsAtOnceWhenTheWalkToAnEnemyIsBlocked() {
        var chases = 0
        val game = object : FakeGame() {
            override suspend fun sleep(ms: Long) {
                if (stage == 1 && section == 2 && respawns == 0) time += ms else super.sleep(ms)
            }
            override suspend fun chase(): Target? =
                if (stage == 1 && section == 2 && respawns == 0) Target("Curse", (chases++ % 2).toFloat(), 0.5f) else null
            override suspend fun play(step: Step) {
                val ms = (step as Step.Move).ms
                if (ms.toInt() == Raid.BOSS) return super.play(step)
                if (ms.toInt() == section + 1) { section++; enemies = 3 }
            }
        }
        run(game)
        assertEquals(1, game.respawns)
        // The first walk toward it, then the second finds it at the same angle.
        assertEquals(2, chases)
    }

    @Test
    fun respawnsAndWalksAgainFromTheStartWhenStuck() {
        val game = object : FakeGame() {
            override suspend fun sleep(ms: Long) {
                // Section 2 of the first stage is only reached after a respawn.
                if (stage == 1 && section == 2 && respawns == 0) time += ms else super.sleep(ms)
            }
            override suspend fun play(step: Step) {
                val ms = (step as Step.Move).ms
                if (ms.toInt() == Raid.BOSS) return super.play(step)
                walks += stage to ms
                if (ms.toInt() == section + 1) { section++; enemies = 3 }
            }
        }
        run(game)
        assertEquals(1, game.respawns)
        assertEquals(listOf(1L, 2, 1, 2, 3, 4), game.walks.filter { it.first == 1 }.map { it.second })
    }

    @Test
    fun resetsWithinSecondsWhenNobodyIsInReach() {
        var resetAt = 0L
        val game = object : FakeGame() {
            override suspend fun sleep(ms: Long) { time += ms }
            override suspend fun hitting() = time < 20_000
            override suspend fun respawn(turn: Float) { if (respawns++ == 0) resetAt = time }
            override suspend fun won() = false.takeIf { time > 5 * 60_000 }
        }
        run(game)
        assertTrue("$resetAt", resetAt in 27_000..30_000)
    }

    @Test
    fun aLongFightIsFineWithoutAnEnemyCounter() {
        val game = object : FakeGame() {
            override suspend fun counters() = Counters(Counter(if (time < 200_000) 1 else 2, SECTIONS), null)
            override suspend fun respawn(turn: Float) = throw Stuck("respawned at $time")
            override suspend fun play(step: Step) {
                if (time > 200_000) throw Retried()
            }
        }
        run(game)
    }

    @Test
    fun theBossIsTriedAgainWhenOutOfReach() {
        val game = object : FakeGame() {
            override suspend fun hitting() = bossWalks != 1
            override suspend fun won() = true.takeIf { bossWalks > 1 }
            override suspend fun respawn(turn: Float) {
                assertEquals(90f, turn)
                super.respawn(turn)
            }
        }
        run(game)
        assertEquals(1, game.respawns)
        assertEquals(2, game.bossWalks)
    }

    @Test
    fun zeroFromTheSectionBeforeDoesNotCount() {
        val game = object : FakeGame() {
            override suspend fun counters() = Counters(Counter(1), Counter(0))
        }
        assertTrue(stuck(game).startsWith("Stage 1, section 2"))
    }

    @Test
    fun aLongFightIsFineWhileEnemiesKeepFalling() {
        val game = object : FakeGame() {
            override suspend fun counters() = Counters(Counter(1), Counter((20 - time / 40_000).toInt().coerceAtLeast(0)))
        }
        assertTrue(stuck(game).startsWith("Stage 1, section 2"))
        assertTrue(game.time > 20 * 40_000)
    }

    @Test
    fun unknownCardsStopTheRunAndAreNamed() {
        val game = FakeGame().apply { card1 = "Brand New"; card2 = "Also New" }
        assertTrue(stuck(game).endsWith("The card boxes read \"Brand New\" and \"Also New\"."))
        assertTrue(game.taps.isEmpty())
        assertEquals(0, game.respawns)
    }

    @Test
    fun championNamesAreNotCards() {
        val game = object : FakeGame() {
            override suspend fun hitting() = attacking
            override suspend fun offer() =
                if (between) super.offer() else Offer("Lightning Assassin", "Medical Ninja", false)
        }
        game.attacking = false
        run(game)
        assertEquals(Mark.AUTO_ATTACK, game.taps.first())
        assertEquals(0, game.respawns)
    }

    @Test
    fun darkenedButtonIsNotTapped() {
        // Slow reading leaves the macro a section behind, so the cards can be up while it still expects a fight.
        val game = object : FakeGame() {
            override suspend fun play(step: Step) {
                section = SECTIONS
                enemies = 0
                between = !picked
            }
        }
        game.card1 = "Brand New"
        game.card2 = "Also New"
        stuck(game)
        assertTrue(game.taps.isEmpty())
    }

    @Test
    fun oneNewCardIsLeftAlone() {
        val game = FakeGame().apply { card2 = "Brand New" }
        run(game)
        assertEquals(Mark.CARD_1, game.taps.first())
    }

    @Test
    fun ignoredCardTapIsRepeatedOnce() {
        var ignored = 0
        val game = object : FakeGame() {
            override suspend fun tap(mark: Mark) {
                if (mark == Mark.CARD_2 && ignored++ == 0) taps += mark else super.tap(mark)
            }
        }
        run(game)
        assertEquals(listOf(Mark.CARD_2, Mark.CARD_2, Mark.NEXT_STAGE), game.taps.take(3))
    }

    @Test
    fun slowReadingCausesNoExtraTaps() {
        val game = object : FakeGame() {
            override suspend fun offer(): Offer {
                time += 7_000
                return super.offer()
            }
        }
        run(game)
        assertEquals(3, game.taps.count { it == Mark.NEXT_STAGE })
        assertEquals(3, game.taps.count { it == Mark.CARD_2 })
    }

    @Test
    fun deadNextStageButtonStopsTheRun() {
        val game = object : FakeGame() {
            override suspend fun tap(mark: Mark) {
                if (mark == Mark.NEXT_STAGE) taps += mark else super.tap(mark)
            }
        }
        assertEquals("Next Stage did not react", stuck(game))
        assertEquals(3, game.taps.count { it == Mark.NEXT_STAGE })
    }

    @Test
    fun doesNothingOutsideARaid() {
        val game = object : FakeGame() {
            override suspend fun counters() = Counters(null, null)
        }
        assertTrue(stuck(game).startsWith("The section counter never showed 1"))
        assertTrue(game.walks.isEmpty() && game.taps.isEmpty())
    }

    @Test
    fun oneWrongEnemyCountDoesNotCutAFightShort() {
        var reads = 0
        val game = object : FakeGame() {
            override suspend fun counters(): Counters {
                val real = (12 - time / 20_000).toInt()
                if (real <= 0) return Counters(Counter(2, SECTIONS), Counter(3))
                if (time > 8_000) reads++
                return Counters(Counter(1, SECTIONS), if (reads == 1) Counter(1) else if (reads == 2) null else Counter(real))
            }
            override suspend fun respawn(turn: Float) = throw Stuck("respawned at $time")
            override suspend fun play(step: Step) {
                if (time > 100_000) throw Retried()
            }
        }
        run(game)
    }

    @Test
    fun pausedTimeDoesNotCountAsOutOfReach() {
        var zeros = 0
        val game = object : FakeGame() {
            override suspend fun counters() = Counters(Counter(1, SECTIONS), Counter((200 - time / 5_000).toInt()))
            override suspend fun hitting() = (time < 10_000 || zeros >= 4).also { if (!it) zeros++ }
            override suspend fun awaitReady() {
                if (zeros == 1 && time < 60_000) time += 60_000
                if (time > 120_000) throw Retried()
            }
            override suspend fun respawn(turn: Float) = throw Stuck("respawned at $time")
        }
        run(game)
        assertEquals(4, zeros)
    }

    @Test
    fun threeLossesSayWhatWentWrong() {
        var raidStart = 0L
        val game = object : FakeGame() {
            override suspend fun won() = false.takeIf { time - raidStart > 5 * 60_000 }
            override suspend fun retry() {
                raidStart = time
                section = 1
                enemies = 3
                between = false
            }
        }
        game.card1 = "Brand New"
        game.card2 = "Also New"
        val reason = stuck(game)
        assertTrue(reason, reason.startsWith("Lost 3 raids in a row. Last problem: "))
        assertTrue(reason, "\"Brand New\"" in reason)
    }

    @Test
    fun walkingStraightAtACloserEnemyIsNotBlocked() {
        var chases = 0
        val game = object : FakeGame() {
            override suspend fun sleep(ms: Long) {
                if (stage == 1 && section == 2 && respawns == 0 && chases < 3) time += ms else super.sleep(ms)
            }
            // Straight ahead each time, and closer after every walk.
            override suspend fun chase(): Target? =
                if (stage == 1 && section == 2 && respawns == 0) Target("Curse", 0f, 0.5f - 0.1f * chases++) else null
            override suspend fun play(step: Step) {
                val ms = (step as Step.Move).ms
                if (ms.toInt() == Raid.BOSS) return super.play(step)
                if (ms.toInt() == section + 1) { section++; enemies = 3 }
            }
        }
        run(game)
        assertEquals(0, game.respawns)
        assertEquals(3, chases)
    }

    @Test
    fun oneLostLookDoesNotTurnAWinIntoALoss() {
        var looks = 0
        val game = object : FakeGame() {
            override suspend fun won(): Boolean? = if (bossWalks > 0) looks++ != 1 else null
        }
        run(game)
        assertEquals("Raids won: 1, lost: 0", log.last())
    }

    @Test
    fun oneBadDamageLookDoesNotRestartAFight() {
        // Without an enemy counter, only one look at the 45 s check fails.
        for (bad in listOf<Boolean?>(null, false)) {
            var start = -1L
            var used = false
            val game = object : FakeGame() {
                override suspend fun counters() = Counters(Counter(if (time < 100_000) 1 else 2, SECTIONS), null)
                override suspend fun hitting(): Boolean? {
                    if (start < 0) start = time
                    if (!used && time - start >= 45_000) { used = true; return bad }
                    return true
                }
                override suspend fun respawn(turn: Float) = throw Stuck("respawned at $time")
                override suspend fun won(): Boolean? = null
                override suspend fun play(step: Step) { if (time > 100_000) throw Retried() }
            }
            run(game)
            assertTrue("$bad", used)
        }
    }

    private companion object {
        const val SECTIONS = 4
        val NOTHING = Offer("", "", false)
    }
}
