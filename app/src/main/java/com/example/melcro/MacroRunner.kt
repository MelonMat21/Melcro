package com.example.melcro

import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class Spot(val x: Float, val y: Float) {
    /** The spot [distance] away, with 0° = forward (up the screen) and 90° = right. */
    fun towards(angle: Float, distance: Float): Spot {
        val radians = Math.toRadians(angle.toDouble())
        return Spot(x + distance * sin(radians).toFloat(), y - distance * cos(radians).toFloat())
    }
}

/** Where the game is on the display. It can start away from 0,0 when Android keeps it clear of a camera cutout. */
data class Screen(val width: Float, val height: Float, val left: Float = 0f, val top: Float = 0f) {
    fun pixels(fraction: Spot) = Spot(left + fraction.x * width, top + fraction.y * height)

    /** The same screen when the game makes room for a bar at the top: it shrinks everything towards the bottom centre. */
    fun below(bar: Float): Screen {
        val scale = 1 - bar / height
        return Screen(width * scale, height * scale, left + width * (1 - scale) / 2, top + bar)
    }
}

sealed interface Step {
    data class Move(val angle: Float, val ms: Long) : Step
    data class Wait(val ms: Long) : Step
    data class Tap(val at: Spot) : Step
    data class Swipe(val from: Spot, val to: Spot, val ms: Long) : Step

    /** A recording of PC keys lasting [ms]. [time] stretches it: 120 takes 120% as long. */
    data class Keys(val presses: List<Press>, val ms: Long, val time: Int = 100) : Step
}

/** One finger, and a second one to [tap] while the first is down. False means Android refused or cancelled it. */
interface Touch {
    suspend fun tap(at: Spot, ms: Long = 60): Boolean
    suspend fun swipe(from: Spot, to: Spot, ms: Long): Boolean
    suspend fun down(from: Spot, to: Spot): Boolean
    suspend fun keep(ms: Long): Boolean

    /** Moves the finger that is down. */
    suspend fun slide(to: Spot): Boolean
    suspend fun up()
}

/** Plays steps in order, touching the screen only while [isReady] is true. */
class MacroRunner(
    private val touch: Touch,
    private val screen: () -> Screen,
    private val joystick: () -> Area,
    private val isReady: () -> Boolean,
    private val pollMs: Long = 250,
    private val button: (Mark) -> Area = { it.default!! },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var failures = 0

    /**
     * Calls [onStep] with the index of each step. False means gestures kept failing and the run was abandoned.
     * [turn] is how many degrees further right than up the screen the steps' forward is.
     */
    suspend fun run(steps: List<Step>, turn: Float = 0f, onStep: (Int) -> Unit = {}): Boolean {
        failures = 0
        return steps.withIndex().all { (index, step) ->
            onStep(index)
            when (step) {
                is Step.Wait -> { delay(step.ms); true }
                is Step.Tap -> gesture { touch.tap(screen().pixels(step.at)) }
                is Step.Swipe -> gesture {
                    touch.swipe(screen().pixels(step.from), screen().pixels(step.to), step.ms)
                }
                is Step.Move -> move(step.copy(angle = turned(step.angle, turn)))
                is Step.Keys -> play(step, turn)
            }
        }
    }

    private suspend fun gesture(send: suspend () -> Boolean): Boolean {
        while (true) {
            awaitReady()
            if (send()) {
                failures = 0
                return true
            }
            if (!mayRetry()) return false
        }
    }

    private suspend fun move(step: Step.Move): Boolean {
        var left = step.ms
        while (left > 0) {
            awaitReady()
            val size = screen()
            val stick = joystick()
            val centre = size.pixels(stick.centre)
            try {
                var ok = touch.down(centre, centre.towards(step.angle, stick.height / 2 * size.height))
                while (ok && left > 0 && isReady()) {
                    val slice = min(left, SLICE_MS)
                    ok = touch.keep(slice)
                    if (ok) {
                        left -= slice
                        failures = 0
                    }
                }
                if (!ok && !mayRetry()) return false
            } finally {
                touch.up()
            }
        }
        return true
    }

    /**
     * Everything follows one clock, so a late gesture doesn't delay the ones after it. The clock stops while paused.
     * Between walks the finger rests in the middle, because putting it down again takes longer than lifting it, which
     * would make every walk too short.
     */
    private suspend fun play(step: Step.Keys, turn: Float): Boolean {
        fun stretched(ms: Long) = ms * step.time / 100
        val presses = step.presses.map { Press(it.key, stretched(it.at), stretched(it.ms)) }
        val end = stretched(step.ms)
        val taps = ArrayDeque(presses.filter { it.key == PcKey.DASH || it.key == PcKey.JUMP })
        val walks = presses.walks()
        val changes = ((walks + taps).flatMap { listOf(it.at, it.at + it.ms) } + end).sorted()
        var held: Spot? = null
        awaitReady()
        var start = now()
        try {
            while (true) {
                val at = now() - start
                if (at >= end && taps.isEmpty()) return true
                if (!isReady()) {
                    touch.up()
                    held = null
                    awaitReady()
                    start = now() - at
                    continue
                }
                val size = screen()
                val stick = joystick()
                val centre = size.pixels(stick.centre)
                val wanted = walks.angleAt(at)?.let { centre.towards(turned(it, turn), stick.height / 2 * size.height) } ?: centre
                val tap = taps.firstOrNull()?.takeIf { it.at <= at }
                val fresh = held == null
                val ok = when {
                    held == null -> touch.down(centre, centre).also {
                        if (it) held = centre
                        start = now() - at
                    }
                    tap != null -> {
                        val mark = if (tap.key == PcKey.DASH) Mark.DASH else Mark.JUMP
                        touch.tap(size.pixels(button(mark).centre), tap.ms.coerceAtLeast(1)).also { if (it) taps.removeFirst() }
                    }
                    wanted != held -> touch.slide(wanted).also { if (it) held = wanted }
                    else -> touch.keep(min((changes.firstOrNull { it > at } ?: end) - at, SLICE_MS).coerceAtLeast(1))
                }
                if (ok) {
                    // Putting the finger down again proves nothing when it is what comes next that Android refuses.
                    if (!fresh) failures = 0
                } else {
                    touch.up()
                    held = null
                    if (!mayRetry()) return false
                    start = now() - at
                }
            }
        } finally {
            touch.up()
        }
    }

    private suspend fun awaitReady() {
        while (!isReady()) delay(pollMs)
    }

    /** A real finger on the screen cancels gestures, so wait for it to lift, about 5 seconds at most. */
    private suspend fun mayRetry(): Boolean {
        failures++
        delay(pollMs)
        return failures < MAX_FAILURES
    }

    private companion object {
        const val SLICE_MS = 200L // how quickly Pause and Stop take effect
        const val MAX_FAILURES = 20
    }
}
