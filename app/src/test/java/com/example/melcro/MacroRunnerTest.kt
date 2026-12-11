package com.example.melcro

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroRunnerTest {

    private class FakeTouch : Touch {
        val log = mutableListOf<String>()
        var held = false
        var heldMs = 0L
        val targets = mutableListOf<Spot>()
        var lastDown: Pair<Spot, Spot>? = null
        var failNext = 0
        var onKeep: suspend () -> Unit = {}

        private fun ok(): Boolean {
            if (failNext == 0) return true
            failNext--
            held = false // Android lifts the finger itself when it cancels a gesture.
            return false
        }

        override suspend fun tap(at: Spot, ms: Long): Boolean = ok().also { log += "tap" }
        override suspend fun swipe(from: Spot, to: Spot, ms: Long): Boolean =
            ok().also { log += "swipe $from $to $ms" }
        override suspend fun down(from: Spot, to: Spot): Boolean {
            lastDown = from to to
            targets += to
            held = true
            log += "down"
            return ok()
        }
        override suspend fun keep(ms: Long): Boolean {
            onKeep()
            yield()
            return ok().also { if (it) heldMs += ms }
        }
        override suspend fun slide(to: Spot): Boolean = ok().also { log += "slide"; targets += to }
        override suspend fun up() {
            if (held) log += "up"
            held = false
        }
    }

    private val touch = FakeTouch()
    private var ready = true
    private val runner = MacroRunner(touch, { Screen(2000f, 1000f) }, { STICK }, isReady = { ready }, pollMs = 1)

    private fun run(vararg steps: Step) = runBlocking {
        withTimeout(5_000) { runner.run(steps.toList()) }
    }

    @Test
    fun holdLastsExactlyAsLongAsAsked() {
        assertTrue(run(Step.Move(0f, 610)))
        assertEquals(610, touch.heldMs)
        assertEquals(listOf("down", "up"), touch.log)
    }

    @Test
    fun losingTheGameLiftsTheFingerThenFinishesTheHold() {
        var polls = 0
        var keeps = 0
        touch.onKeep = { if (++keeps == 2) ready = false }
        val runner = MacroRunner(touch, { Screen(2000f, 1000f) }, { STICK }, isReady = {
            if (!ready && ++polls > 3) {
                assertFalse("finger must be up while waiting", touch.held)
                ready = true
            }
            ready
        }, pollMs = 1)
        runBlocking { withTimeout(5_000) { assertTrue(runner.run(listOf(Step.Move(0f, 1_000)))) } }
        assertEquals(listOf("down", "up", "down", "up"), touch.log)
        assertEquals(1_000, touch.heldMs)
    }

    @Test
    fun sendsNothingUntilReady() = runBlocking {
        ready = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) { runner.run(listOf(Step.Tap(Spot(0f, 0f)))) }
        repeat(20) { yield() }
        assertTrue(touch.log.isEmpty())
        ready = true
        withTimeout(5_000) { job.join() }
        assertEquals(listOf("tap"), touch.log)
    }

    @Test
    fun stoppingLiftsTheFinger() = runBlocking {
        val job = launch { runner.run(listOf(Step.Move(0f, 1_000_000))) }
        while (!touch.held) yield()
        job.cancelAndJoin()
        assertFalse(touch.held)
    }

    @Test
    fun cancelledTapIsRetried() {
        touch.failNext = 1
        assertTrue(run(Step.Tap(Spot(0f, 0f))))
        assertEquals(listOf("tap", "tap"), touch.log)
    }

    @Test
    fun playsEveryStepInOrder() = runBlocking {
        val seen = mutableListOf<Int>()
        val swipe = Step.Swipe(Spot(0f, 0f), Spot(0.5f, 1f), 300)
        assertTrue(runner.run(listOf(Step.Tap(Spot(0f, 0f)), Step.Wait(1), swipe, Step.Move(0f, 200))) { seen += it })
        assertEquals(listOf(0, 1, 2, 3), seen)
        assertEquals(listOf("tap", "swipe ${Spot(0f, 0f)} ${Spot(1000f, 1000f)} 300", "down", "up"), touch.log)
    }

    @Test
    fun givesUpWhenGesturesKeepFailing() {
        touch.failNext = Int.MAX_VALUE
        assertFalse(run(Step.Move(0f, 1_000), Step.Tap(Spot(0f, 0f))))
        assertFalse(touch.held)
        assertFalse("tap" in touch.log)
    }

    @Test
    fun anglesAreClockwiseFromForward() {
        val centre = Spot(100f, 100f)
        fun check(angle: Float, x: Float, y: Float) {
            val end = centre.towards(angle, 50f)
            assertEquals(x, end.x, 0.01f)
            assertEquals(y, end.y, 0.01f)
        }
        check(0f, 100f, 50f)
        check(90f, 150f, 100f)
        check(180f, 100f, 150f)
        check(270f, 50f, 100f)
    }

    @Test
    fun walksTheRightWayWhenTheCameraLooksElsewhere() {
        fun pushes(angle: Float, turn: Float): List<Spot> {
            touch.targets.clear()
            runBlocking {
                val press = Press(if (angle == 0f) PcKey.UP else PcKey.DOWN, 0, 100)
                val sprint = Press(PcKey.SPRINT, 0, 100)
                runner.run(listOf(Step.Move(angle, 100), Step.Keys(listOf(press, sprint), 100)), turn)
            }
            return touch.targets.toList()
        }
        assertEquals(pushes(180f, 0f), pushes(0f, 180f))
        assertNotEquals(pushes(0f, 0f), pushes(0f, 180f))
    }

    @Test
    fun joystickIsPushedToTheEdgeOfItsBox() {
        assertTrue(run(Step.Move(0f, 200)))
        val (from, to) = touch.lastDown!!
        assertEquals(500f, from.x, 0.01f)
        assertEquals(500f, from.y, 0.01f)
        assertEquals(500f, to.x, 0.01f)
        assertEquals(400f, to.y, 0.01f)
    }

    @Test
    fun positionsScaleWithTheScreen() {
        assertEquals(Spot(600f, 500f), Screen(2000f, 1000f, left = 100f).pixels(Spot(0.25f, 0.5f)))
        assertEquals(Spot(500f, 500f), Screen(2000f, 1000f).pixels(Spot(0.25f, 0.5f)))
    }

    private companion object {
        val STICK = Area(0.2f, 0.4f, 0.3f, 0.6f)
    }

    @Test
    fun marksFollowTheGameBelowAStatusBar() {
        // Where the auto attack button was with and without the status bar, at 1600x900.
        val button = Spot(1124f / 1600, 820f / 900)
        val moved = Screen(1600f, 900f).below(36f).pixels(button)
        assertEquals(1111f, moved.x, 1f)
        assertEquals(823f, moved.y, 1f)
        assertEquals(Screen(1600f, 900f), Screen(1600f, 900f).below(0f))
    }
}
