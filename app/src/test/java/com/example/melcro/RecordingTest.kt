package com.example.melcro

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingTest {
    @Test
    fun builtInRaidsAreComplete() {
        for (raid in BUILT_IN) for (part in raid.parts) {
            val file = java.io.File("src/main/assets/raids/${raid.name}/${builtInFile(part)}")
            assertEquals(part, recordingPart(file.name))
            assertTrue(file.path, parseRecording(file.readText()).presses.isNotEmpty())
        }
    }

    private val recording = parseRecording(
        """
        0 | KEY | 1000 | sc011
        0 | KEY | 2000 | sc02A
        400 | KEY | 400 | sc01E
        600 | KEY | 50 | sc039
        1500 | KEY | 200 | sc020
        2000 | WAIT | 0 | 0
        """.trimIndent(),
    )

    /** Writes down what the fingers do and when. Gestures take pretend time, which is added to the real time of waits. */
    private class TimedTouch : Touch {
        private val born = System.nanoTime()
        private var pretend = 0L
        var time
            get() = pretend + (System.nanoTime() - born) / 1_000_000
            set(value) { pretend += value - time }
        var failAt = -1L
        var onKeep: () -> Unit = {}
        val log = mutableListOf<String>()
        private var down = false

        private fun act(what: String): Boolean {
            if (failAt in 0..time) { failAt = -1; down = false; return false }
            log += "$time $what"
            time += 20
            return true
        }
        private fun way(to: Spot) = "${to.x.toInt()},${to.y.toInt()}"
        override suspend fun tap(at: Spot, ms: Long) = act(if (down) "tap $ms while walking" else "tap $ms")
        override suspend fun swipe(from: Spot, to: Spot, ms: Long) = act("swipe")
        override suspend fun down(from: Spot, to: Spot) = act("down ${way(to)}").also { down = it }
        override suspend fun slide(to: Spot) = act("slide ${way(to)}")
        override suspend fun keep(ms: Long): Boolean { onKeep(); time += ms; return true }
        override suspend fun up() { if (down) log += "$time up"; down = false }
    }

    private fun play(touch: TimedTouch, step: Step, ready: () -> Boolean = { true }) {
        val runner = MacroRunner(
            touch, { Screen(1000f, 1000f) }, { Area(0.4f, 0.4f, 0.6f, 0.6f) }, ready, pollMs = 1,
            now = { touch.time },
        )
        runBlocking { withTimeout(10_000) { assertTrue(runner.run(listOf(step))) } }
    }

    private fun times(touch: TimedTouch) = touch.log.map { it.substringBefore(" ").toLong() }

    @Test
    fun keysAreHeldTogetherAndOnTime() {
        val touch = TimedTouch()
        play(touch, recording)
        assertEquals(
            listOf(
                "down 500,500", "slide 500,400", "slide 429,429", "tap 50 while walking", "slide 500,400",
                "slide 500,500", "slide 600,500", "slide 500,500", "up",
            ),
            touch.log.map { it.substringAfter(" ") },
        )
        for ((wanted, real) in listOf(0L, 0, 400, 600, 800, 1_000, 1_500, 1_700, 2_000).zip(times(touch))) {
            assertEquals(wanted.toFloat(), real.toFloat(), 60f)
        }
    }

    @Test
    fun timeCanBeStretched() {
        val touch = TimedTouch()
        play(touch, recording.copy(time = 200))
        assertEquals(4_000f, times(touch).last().toFloat(), 60f)
    }

    @Test
    fun pausingCarriesOnWhereItStopped() {
        val touch = TimedTouch()
        var waits = 0
        touch.onKeep = { if (touch.time > 100 && waits == 0) waits = 1 }
        play(touch, Step.Keys(listOf(Press(PcKey.UP, 0, 1_000), Press(PcKey.SPRINT, 0, 1_000)), 1_000)) {
            if (waits in 1..5) { if (waits++ > 1) touch.time += 1_000; false } else true
        }
        assertEquals(listOf("down 500,500", "slide 500,400", "up", "down 500,500", "slide 500,400", "up"), touch.log.map { it.substringAfter(" ") })
        val at = times(touch)
        assertEquals(1_000f, (at[2] - at[1] + at[5] - at[4]).toFloat(), 60f)
    }

    @Test
    fun aRefusedTapIsTriedAgain() {
        val touch = TimedTouch().apply { failAt = 600 }
        play(touch, recording)
        assertEquals(1, touch.log.count { "tap" in it })
        assertEquals("up", touch.log.last().substringAfter(" "))
    }

    @Test
    fun withoutShiftItWalksLessFar() {
        val walks = listOf(Press(PcKey.UP, 0, 1_000), Press(PcKey.LEFT, 400, 600), Press(PcKey.SPRINT, 600, 900)).walks()
        assertEquals(
            listOf(
                Press(PcKey.UP, 0, 200), Press(PcKey.UP, 400, 100), Press(PcKey.UP, 600, 400),
                Press(PcKey.LEFT, 400, 100), Press(PcKey.LEFT, 600, 400),
            ),
            walks,
        )
    }

    @Test
    fun givesUpWhenEveryTapIsRefused() {
        val touch = object : Touch by TimedTouch() { override suspend fun tap(at: Spot, ms: Long) = false }
        val runner = MacroRunner(touch, { Screen(1000f, 1000f) }, { Area(0.4f, 0.4f, 0.6f, 0.6f) }, { true }, pollMs = 1)
        assertFalse(runBlocking { withTimeout(10_000) { runner.run(listOf(recording)) } })
    }

    @Test
    fun oppositeKeysCancelOut() {
        val both = listOf(Press(PcKey.LEFT, 0, 100), Press(PcKey.RIGHT, 0, 100))
        assertNull(both.angleAt(50))
        assertEquals(225f, listOf(Press(PcKey.LEFT, 0, 9), Press(PcKey.DOWN, 0, 9)).angleAt(0)!!, 0.01f)
    }

    @Test
    fun recordingSurvivesSaving() {
        assertEquals(2_000, recording.ms)
        assertEquals(5, recording.presses.size)
        assertEquals(listOf(recording), decodePath(encodePath(listOf(recording))))
        assertEquals(0, parseRecording("0 | WAIT | 0 | 0").ms)
    }

    @Test
    fun whatCannotBeCopiedIsRefused() {
        for (line in listOf("281 | RD | 0 | 0", "0 | KEY | 5 | sc999", "x | KEY | 5 | sc011", "0 | KEY", "hello")) {
            assertThrows(line, IllegalArgumentException::class.java) { parseRecording(line) }
        }
    }

    @Test
    fun fileNamesSayWhichPartTheyAre() {
        assertEquals(3, recordingPart("raid_s3.rec"))
        assertEquals(Raid.BOSS, recordingPart("boss.rec"))
        for (name in listOf("raid.rec", "raid_s0.rec", "raid_s11.rec", "chest.rec")) assertNull(name, recordingPart(name))
    }
}
