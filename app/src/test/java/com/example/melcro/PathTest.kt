package com.example.melcro

import org.junit.Assert.assertEquals
import org.junit.Test

class PathTest {
    private val path = listOf(
        Step.Move(315f, 1_500),
        Step.Wait(400),
        Step.Tap(Spot(0.25f, 0.5f)),
        Step.Swipe(Spot(0.7f, 0.5f), Spot(0.3f, 0.5f), 500),
    )

    @Test
    fun pathSurvivesSaving() {
        assertEquals(path, decodePath(encodePath(path)))
        assertEquals(emptyList<Step>(), decodePath(encodePath(emptyList())))
    }

    @Test
    fun stepsAreReadable() {
        assertEquals(
            listOf(
                "Walk forward left, 1.5 s", "Wait 0.4 s", "Tap at 25%, 50%", "Swipe 70%, 50% to 30%, 50%, 0.5 s",
            ),
            path.map { it.label() },
        )
        assertEquals("Walk at 20°, 1.0 s", Step.Move(20f, 1_000).label())
    }

    @Test
    fun stepsKeepASensibleLength() {
        assertEquals(Step.Wait(100), Step.Wait(400).longer(-1_000))
        assertEquals(Step.Move(0f, 60_000), Step.Move(0f, 59_950).longer(100))
        assertEquals(3_000, (path[3].longer(10_000) as Step.Swipe).ms)
    }

    @Test
    fun turningWrapsAround() {
        assertEquals(355f, turned(0f, -5f), 0f)
        assertEquals(10f, turned(355f, 15f), 0f)
    }

    @Test
    fun raidHasItsSectionsThenTheBoss() {
        assertEquals(listOf("Section 1", "Section 2", "Boss"), Raid(1, "x", 2).parts.map(Raid::partName))
    }
}
