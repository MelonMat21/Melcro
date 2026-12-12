package com.example.melcro

import kotlin.math.atan2

/** A key the PC macro holds down, with its scan code. */
enum class PcKey(val code: String) {
    UP("sc011"), LEFT("sc01E"), DOWN("sc01F"), RIGHT("sc020"), DASH("sc010"), JUMP("sc039"), SPRINT("sc02A"),
}

/** [key] goes down [at] ms after the start and stays down for [ms]. */
data class Press(val key: PcKey, val at: Long, val ms: Long)

/** Which way the walking keys held at [time] point, or null when they point nowhere. */
fun List<Press>.angleAt(time: Long): Float? {
    val held = filter { time >= it.at && time < it.at + it.ms }.map { it.key }.toSet()
    fun one(key: PcKey) = if (key in held) 1 else 0
    val right = one(PcKey.RIGHT) - one(PcKey.LEFT)
    val up = one(PcKey.UP) - one(PcKey.DOWN)
    if (right == 0 && up == 0) return null
    return turned(Math.toDegrees(atan2(right.toDouble(), up.toDouble())).toFloat(), 0f)
}

/**
 * The walking keys, cut where one of them or Shift changes. The PC only sprints with Shift, but the joystick always
 * sprints, so a stretch without Shift ends early: that covers the same distance in the same time.
 */
fun List<Press>.walks(): List<Press> {
    val sprints = filter { it.key == PcKey.SPRINT }
    val walks = filter { it.key in WALKING }
    val changes = (walks + sprints).flatMap { listOf(it.at, it.at + it.ms) }.distinct().sorted()
    return walks.flatMap { walk ->
        changes.filter { it >= walk.at && it <= walk.at + walk.ms }.zipWithNext { from, to ->
            val sprinting = sprints.any { from >= it.at && from < it.at + it.ms }
            Press(walk.key, from, if (sprinting) to - from else (to - from) * WALK_PERCENT / 100)
        }
    }
}

/**
 * Reads a path file of the PC macro, one "start | KEY | length | scan code" per line. It ends at its WAIT line.
 * Throws [IllegalArgumentException] for anything that can't be played the same way, rather than playing it wrong.
 */
fun parseRecording(text: String): Step.Keys {
    val presses = mutableListOf<Press>()
    var end = 0L
    for (line in text.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }) {
        val words = line.split("|").map { it.trim() }
        fun time(at: Int) = requireNotNull(words.getOrNull(at)?.toLongOrNull()?.takeIf { it >= 0 }) { "can't read: $line" }
        when (words.getOrNull(1)) {
            "WAIT" -> end = maxOf(end, time(0) + time(2))
            "KEY" -> {
                val code = words.getOrNull(3).orEmpty()
                end = maxOf(end, time(0) + time(2))
                val key = requireNotNull(PcKey.entries.firstOrNull { it.code.equals(code, true) }) { "unknown key $code" }
                presses += Press(key, time(0), time(2))
            }
            else -> throw IllegalArgumentException("it uses the mouse, or isn't a recording")
        }
    }
    return Step.Keys(presses.sortedBy { it.at }, end)
}

/** "raid_s2.rec" is section 2 and "boss.rec" the boss. Null for files that aren't part of a raid. */
fun recordingPart(fileName: String): Int? {
    if (fileName.equals("boss.rec", true)) return Raid.BOSS
    return PART.matchEntire(fileName)?.groupValues?.get(1)?.toInt()?.takeIf { it in Raid.SECTIONS }
}

private val PART = Regex("""raid_s(\d{1,2})\.rec""", RegexOption.IGNORE_CASE)

private val WALKING = setOf(PcKey.UP, PcKey.LEFT, PcKey.DOWN, PcKey.RIGHT)

// How fast the PC walks compared with sprinting, measured in videos of Marines: 45 to 52.
private const val WALK_PERCENT = 50
