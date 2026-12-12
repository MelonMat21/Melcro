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
        // The grey square hidden in a white strip is found where it is.
        val strip = IntArray(10 * 4) { 0xFFFFFF }.also { for (y in 1..2) for (x in 6..7) it[y * 10 + x] = grey[0] }
        assertEquals(6 to 1, findToggle(strip, 10, on = IntArray(4) { green[0] }, off = IntArray(4) { grey[0] }, size = 2))
        assertEquals(Toggle.UNKNOWN, classify(halfway, on = green, off = grey))
        // The dark card screen without a button: 0.12 from OFF, as measured in the game.
        val darkGround = IntArray(16) { 0xFF414141.toInt() }
        assertEquals(Toggle.UNKNOWN, classify(darkGround, on = green, off = grey))
        assertEquals(Toggle.UNKNOWN, classify(green, on = green, off = green))
    }

    @Test
    fun pointsAtTheNearestEnemy() {
        val team = setOf("Solo", "Hunter")
        fun word(text: String, x: Float, y: Float) = Word(text, Spot(x, y))
        // Straight ahead, from the real screenshot: Bound Spirit far up the street, the champions around the player.
        val ahead = enemyAngle(listOf(word("Solo", 0.5f, 0.6f), word("Bound", 0.51f, 0.36f), word("x2", 0.5f, 0.3f)), team, 2.22f)!!
        assertEquals("Bound", ahead.name)
        assertEquals(5f, ahead.angle, 5f)
        // A misread champion name above the team is still the team: "Hunser" and "SoloHunter" aren't enemies.
        assertEquals(null, enemyAngle(listOf(word("Hunser", 0.55f, 0.4f), word("SoloHunter", 0.45f, 0.4f)), team, 2.22f))
        // To the right: 90 degrees. Champions and words close to the player are never targets.
        assertEquals(90f, enemyAngle(listOf(word("Bud", 0.7f, 0.62f), word("Hunter", 0.9f, 0.62f)), team, 2.22f)!!.angle, 1f)
        assertEquals(null, enemyAngle(listOf(word("Hunter", 0.5f, 0.3f), word("Slow", 0.52f, 0.6f)), team, 2.22f))
    }

    @Test
    fun findsTheTickedTeam() {
        fun ticked(file: String): Int? {
            val image = javax.imageio.ImageIO.read(javaClass.classLoader!!.getResource(file))
            val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
            // The rows are looked for where the app looks, in the second quarter of the screen.
            val left = image.width / 4
            val part = image.getRGB(left, 0, image.width / 4, image.height, null, 0, image.width / 4)
            val rows = teamRows(part, image.width / 4).map { (x, y) -> x + left to y }
            return tickedRow(pixels, image.width, rows)
        }
        assertEquals(0, ticked("team1_ticked.png"))
        assertEquals(1, ticked("team2_ticked.png"))
    }

    @Test
    fun findsTheTeamRows() {
        val blue = 0xFF9FCEEC.toInt()
        // 100 x 1000 picture with digits 20 tall at x 30: a thin 1, then 2 to 4 wider. Wider light blue elsewhere is ignored.
        fun picture(withOne: Boolean) = IntArray(100 * 1000).also { p ->
            fun box(left: Int, top: Int, w: Int, h: Int) { for (y in top until top + h) for (x in left until left + w) p[y * 100 + x] = blue }
            if (withOne) box(28, 190, 4, 20)
            for (row in 1..3) box(25, 190 + row * 100, 10, 20)
            box(60, 500, 30, 20)
        }
        val rows = listOf(29 to 199, 29 to 299, 29 to 399, 29 to 499)
        assertEquals(rows.map { it.second }, teamRows(picture(true), 100).map { it.second })
        // Row 1 covered: it's put one gap above row 2.
        assertEquals(rows.map { it.second }, teamRows(picture(false), 100).map { it.second })
        assertEquals(emptyList<Pair<Int, Int>>(), teamRows(IntArray(100 * 1000), 100))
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
        for (zero in listOf("0 DPS", "/ 0 DPS", "O DPS", "\\ 0DPS", "&O DPS Stage f", "✔0 DPS")) assertEquals(false, hitting(zero))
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
