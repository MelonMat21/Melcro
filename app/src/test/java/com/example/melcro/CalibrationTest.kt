package com.example.melcro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationTest {
    @Test
    fun areaSurvivesSaving() {
        val area = Area(0.1f, 0.25f, 0.5f, 0.75f)
        assertEquals(area, Area.load(area.save()))
        assertNull(Area.load("0.1,broken"))
    }

    @Test
    fun boxCanBeDrawnInAnyDirectionAndStaysOnTheScreen() {
        assertEquals(Area(0.2f, 0f, 0.6f, 0.5f), Area.between(Spot(0.6f, 0.5f), Spot(0.2f, -0.3f)))
    }

    @Test
    fun movementWorksWithoutCalibration() {
        assertNotNull(Mark.JOYSTICK.default)
    }

    @Test
    fun barMovesOffTheCountersButNoFurtherThanNeeded() {
        val screen = Screen(1000f, 600f)
        val wanted = Spot(400f, 0f)
        assertEquals(wanted, freeSpot(200f, 50f, wanted, screen, listOf(Area(0f, 0f, 400f, 40f))))
        assertEquals(Spot(400f, 40f), freeSpot(200f, 50f, wanted, screen, listOf(Area(300f, 0f, 700f, 40f))))
        assertNull(freeSpot(200f, 50f, wanted, screen, listOf(Area(0f, 0f, 1000f, 600f))))
    }

    @Test
    fun readsCounters() {
        assertEquals(Counter(2), parseCounter("2"))
        assertEquals(Counter(1, 4), parseCounter("1/4"))
        assertEquals(Counter(1, 4), parseCounter(" l / 4 "))
        assertEquals(Counter(0), parseCounter("O"))
        assertEquals(Counter(10), parseCounter("1O"))
    }

    @Test
    fun unclearCountersAreNotGuessed() {
        assertNull(parseCounter(""))
        assertNull(parseCounter("x"))
        assertNull(parseCounter("3 12"))
        assertNull(parseCounter("99999999999999"))
    }

    @Test
    fun bothReadingsHaveToAgree() {
        assertEquals(Counter(6), agree(plain = "", anchored = "Level 256"))
        assertEquals(Counter(0), agree(plain = "", anchored = "Level 25 O"))
        assertEquals(Counter(1, 2), agree(plain = "1/2", anchored = "Level 25 1/2"))
        assertEquals(Counter(252), agree(plain = "252", anchored = "unreadable"))
        assertNull(agree(plain = "11", anchored = "Level 251"))
        assertEquals(Counter(1, 4), agree(plain = "1/4", anchored = "Level 25 v4"))
        assertNull(agree(plain = "1/4", anchored = "Level 25 2/4"))
        assertEquals(Counter(1), agree(plain = "7", anchored = "Level 251"))
        assertEquals(Counter(6), agree(plain = "b", anchored = "Level 256"))
        assertNull(agree(plain = "7", anchored = ""))
        assertEquals(Counter(4), agree(plain = "1 4", anchored = "Level 25 4"))
        assertNull(agree(plain = "", anchored = "Level 25"))
        assertNull(agree(plain = "", anchored = "Level 2"))
        assertNull(agree(plain = "", anchored = ""))
    }

    private val green = IntArray(16) { 0xFF20C040.toInt() }
    private val grey = IntArray(16) { 0xFF606060.toInt() }

    @Test
    fun recognisesOnAndOff() {
        val nearlyGreen = IntArray(16) { 0xFF28B848.toInt() }
        assertEquals(Toggle.ON, classify(nearlyGreen, on = green, off = grey))
        assertEquals(Toggle.OFF, classify(grey, on = green, off = grey))
    }

    @Test
    fun anythingElseIsUnknown() {
        val covered = IntArray(16) { 0xFFFFFFFF.toInt() }
        val halfway = IntArray(16) { if (it % 2 == 0) green[it] else grey[it] }
        assertEquals(Toggle.UNKNOWN, classify(covered, on = green, off = grey))
        assertEquals(Toggle.UNKNOWN, classify(halfway, on = green, off = grey))
        // The dark card screen without a button: 0.12 from OFF, as measured in the game.
        val darkGround = IntArray(16) { 0xFF414141.toInt() }
        assertEquals(Toggle.UNKNOWN, classify(darkGround, on = green, off = grey))
        assertEquals(Toggle.UNKNOWN, classify(green, on = green, off = green))
    }

    @Test
    fun recognisesTheEndOfARaid() {
        fun won(vararg lines: String) = raidWon(lines.map { line -> line.split(" ").map { Word(it, Spot(0f, 0f)) } })
        assertEquals(true, won("Marines (Tier 1)", "VICTORY"))
        assertEquals(true, won("Items Obtained", "Click to continue..."))
        assertEquals(true, won("Raid Completed", "Return", "Retry"))
        assertEquals(true, won("Raid Comple", "Return", "Retry"))
        assertEquals(false, won("Out of Time", "Return", "Retry"))
        assertNull(won("Raid - Boss", "Marine Captain", "Forfeit"))
        assertNull(won("Raid - Boss", "Results", "0 DPS"))
        assertEquals(Spot(0.1f, 0.2f), resultsButton(listOf(listOf(Word("Results", Spot(0.1f, 0.2f))))))
        assertNull(resultsButton(listOf(listOf(Word("Forfeit", Spot(0.1f, 0.2f))))))
    }

    @Test
    fun findsTheWayToTheNextRaid() {
        fun line(y: Float, vararg words: String) = words.mapIndexed { i, word -> Word(word, Spot(i / 10f, y)) }
        val results = line(0.8f, "Return", "Retry", "Next", "Tier")
        assertEquals(Spot(0f, 0.5f), retryButton(listOf(line(0.5f, "Results"), line(0.6f, "Big", "Chest", "Open"))))
        assertEquals(Spot(0.1f, 0.8f), retryButton(listOf(line(0.5f, "Results"), results)))
        assertEquals(Spot(0.2f, 0.65f), retryButton(listOf(results, line(0.65f, "Tap", "to", "continue..."))))
        val asked = listOf(line(0.3f, "Retry"), line(0.5f, "Retry", "Raid?"), line(0.62f, "Cancel", "Retry"), results)
        assertEquals(Spot(0.1f, 0.62f), retryButton(asked))
        assertTrue(asksToRetry(asked))
        assertFalse(asksToRetry(listOf(results)))
        assertNull(retryButton(listOf(line(0.6f, "Big", "Chest", "Open"))))
    }

    @Test
    fun zeroDamageMeansNotHitting() {
        for (zero in listOf("0 DPS", "/ 0 DPS", "O DPS", "\\ 0DPS")) assertEquals(false, hitting(zero))
        for (some in listOf("208 DPS", "/ 5 DPS", "10 DPS", "/ 1,200 DPS")) assertEquals(true, hitting(some))
        for (other in listOf("", "Store", "0")) assertNull(hitting(other))
    }

    @Test
    fun onlyTheRealRespawnButtonIsFound() {
        fun line(y: Float, vararg words: String) = words.mapIndexed { i, word -> Word(word, Spot(i / 10f, y)) }
        val menu = listOf(line(0.1f, "People", "Settings"), line(0.9f, "Leave"), line(0.8f, "R", "Respawn"))
        assertEquals(Spot(0.1f, 0.8f), respawnButton(menu))
        assertFalse(asksToRespawn(menu))
        val question = line(0.4f, "Are", "you", "sure", "you", "want", "to", "respawn", "your", "character?")
        val asked = listOf(question, line(0.5f, "Don't", "Respawn"), line(0.6f, "Respawn"))
        assertTrue(asksToRespawn(asked))
        assertEquals(Spot(0f, 0.6f), respawnButton(asked))
        assertEquals(Spot(0f, 0.5f), respawnButton(listOf(question, line(0.5f, "Respawn", "Don't", "Respawn"))))
        assertNull(respawnButton(listOf(question, line(0.5f, "Don't", "Respawn"))))
    }
}
