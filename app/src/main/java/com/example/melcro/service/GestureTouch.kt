package com.example.melcro

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.SystemClock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.round

/** Sends touches through the accessibility service, one gesture at a time. */
class GestureTouch(private val service: AccessibilityService) : Touch {
    private var held: StrokeDescription? = null

    // Whole pixels, because a held finger can only continue from the exact pixel it stopped on.
    private var heldAt = Spot(0f, 0f)
    private var nudge = 1f

    override suspend fun tap(at: Spot, ms: Long): Boolean {
        // Android cancels a held finger unless it continues in the same gesture, and refuses a new finger in its first ms.
        val stroke = held ?: return send(StrokeDescription(path(at), 0, ms))
        return hold(nudged(stroke, ms + 1), StrokeDescription(path(at), 1, ms))
    }

    override suspend fun swipe(from: Spot, to: Spot, ms: Long) = send(StrokeDescription(path(from, to), 0, ms))

    override suspend fun down(from: Spot, to: Spot): Boolean {
        heldAt = Spot(round(to.x), round(to.y))
        // Android also refuses a finger that will be held but doesn't move at all.
        if (from == to) heldAt = heldAt.copy(x = heldAt.x + 1)
        return hold(StrokeDescription(path(from, heldAt), 0, SLIDE_MS, true))
    }

    /**
     * The finger stays down between gestures, so this mostly waits. It moves one pixel each time because Android
     * rejects a continued gesture that never moves, and to find out whether the hold was cancelled.
     */
    override suspend fun keep(ms: Long): Boolean {
        val stroke = held ?: return false
        val end = SystemClock.uptimeMillis() + ms
        if (!hold(nudged(stroke, NUDGE_MS))) return false
        delay(end - SystemClock.uptimeMillis())
        return true
    }

    override suspend fun slide(to: Spot): Boolean {
        val stroke = held ?: return false
        val from = heldAt
        heldAt = Spot(round(to.x), round(to.y))
        if (heldAt == from) return true
        return hold(stroke.continueStroke(path(from, heldAt), 0, NUDGE_MS, true))
    }

    private fun nudged(stroke: StrokeDescription, ms: Long): StrokeDescription {
        val from = heldAt
        heldAt = from.copy(x = from.x + nudge)
        nudge = -nudge
        return stroke.continueStroke(path(from, heldAt), 0, ms, true)
    }

    override suspend fun up() {
        val stroke = held ?: return
        held = null
        send(stroke.continueStroke(path(heldAt), 0, 1, false))
    }

    private suspend fun hold(stroke: StrokeDescription, other: StrokeDescription? = null): Boolean {
        val ok = send(stroke, other)
        held = if (ok) stroke else null
        return ok
    }

    // Not cancellable on purpose: Stop must wait for the current gesture, or up() could not continue it.
    // The timeout is for Android never answering, which would otherwise leave the macro stuck for good.
    private suspend fun send(stroke: StrokeDescription, other: StrokeDescription? = null): Boolean = withContext(NonCancellable) {
        withTimeoutOrNull(stroke.duration + ANSWER_MS) {
            suspendCancellableCoroutine { done ->
                val callback = object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gesture: GestureDescription) = done.resume(true)
                    override fun onCancelled(gesture: GestureDescription) = done.resume(false)
                }
                val gesture = GestureDescription.Builder().addStroke(stroke).apply { other?.let(::addStroke) }.build()
                if (!service.dispatchGesture(gesture, callback, null)) done.resume(false)
            }
        } ?: false
    }

    private fun path(from: Spot, to: Spot? = null) = Path().apply {
        moveTo(from.x, from.y)
        if (to != null) lineTo(to.x, to.y)
    }

    private companion object {
        const val SLIDE_MS = 80L
        const val NUDGE_MS = 20L
        const val ANSWER_MS = 2_000L
    }
}
