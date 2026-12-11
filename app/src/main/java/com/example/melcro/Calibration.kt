package com.example.melcro

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A box on the game screen, in fractions of the game area so it survives a change of resolution. */
data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val centre get() = Spot((left + right) / 2, (top + bottom) / 2)
    val width get() = right - left
    val height get() = bottom - top

    fun save() = "$left,$top,$right,$bottom"

    companion object {
        fun load(text: String): Area? {
            val n = text.split(",").mapNotNull { it.toFloatOrNull() }
            return if (n.size == 4) Area(n[0], n[1], n[2], n[3]) else null
        }

        fun between(a: Spot, b: Spot) = Area(
            min(a.x, b.x).coerceIn(0f, 1f), min(a.y, b.y).coerceIn(0f, 1f),
            max(a.x, b.x).coerceIn(0f, 1f), max(a.y, b.y).coerceIn(0f, 1f),
        )
    }
}

enum class Kind { POSITION, TOGGLE, NUMBER, TEXT }

/** Everything the macro needs to find on the screen. The defaults were measured in BlueStacks at 1600x900. */
enum class Mark(val label: String, val kind: Kind, val default: Area? = null) {
    JOYSTICK("Joystick", Kind.POSITION, Area(0.0565f, 0.693f, 0.1915f, 0.933f)),
    DASH("Dash button", Kind.POSITION, Area(0.843f, 0.42f, 0.951f, 0.62f)),
    JUMP("Jump button", Kind.POSITION, Area(0.843f, 0.65f, 0.951f, 0.85f)),
    AUTO_ATTACK("Auto attack button", Kind.TOGGLE),
    SECTION("Section counter", Kind.NUMBER),
    ENEMIES("Enemy counter (leave out if the game covers it)", Kind.NUMBER),
    DPS("Damage per second", Kind.TEXT, Area(0f, 0.22f, 0.1f, 0.3f)),
    CARD_1("Card 1 name", Kind.TEXT),
    CARD_2("Card 2 name", Kind.TEXT),
    NEXT_STAGE("Next Stage", Kind.TEXT),
    START_RAID("Start", Kind.TEXT),
    RESULTS("Results", Kind.TEXT),
    RETRY("Retry", Kind.TEXT),
}

/**
 * The place nearest to [wanted] where a bar of this size covers none of [avoid]. All in pixels, and only in the top part
 * of the screen, so the macro's own touches don't land on the bar. Null when there is no such place.
 */
fun freeSpot(width: Float, height: Float, wanted: Spot, screen: Screen, avoid: List<Area>): Spot? {
    val across = generateSequence(0f) { it + BAR_STEP }.takeWhile { it <= screen.width - width } + wanted.x
    val down = generateSequence(0f) { it + BAR_STEP }.takeWhile { it <= screen.height * BAR_DEPTH } + wanted.y
    return across.flatMap { x -> down.map { y -> Spot(x, y) } }
        .filter { at ->
            avoid.none { at.x < it.right && at.x + width > it.left && at.y < it.bottom && at.y + height > it.top }
        }
        .minByOrNull { hypot(it.x - wanted.x, it.y - wanted.y) }
}

/** How far down the screen the bar may go. */
const val BAR_DEPTH = 0.35f
private const val BAR_STEP = 10f

/** A counter such as "2" or "1/4". */
data class Counter(val value: Int, val total: Int? = null) {
    override fun toString() = if (total == null) "$value" else "$value/$total"
}

/** Null when the text holds no number, or more than one, because a wrong count is worse than none. */
fun parseCounter(text: String): Counter? {
    val match = COUNTER.findAll(fixLookalikes(text)).singleOrNull() ?: return null
    val value = match.groupValues[1].toIntOrNull() ?: return null
    return Counter(value, match.groupValues[2].toIntOrNull())
}

/**
 * Combines two ways of reading the same counter. [plain] is only reliable for two digits or more. [anchored], read with
 * [ANCHOR] in front, is reliable for single digits but can drop part of a longer number, so then both must agree.
 */
fun agree(plain: String, anchored: String): Counter? {
    val first = if (fixLookalikes(plain).count { it.isDigit() } > 1) parseCounter(plain) else null
    val rest = anchored.filterNot { it.isWhitespace() }.substringAfter(ANCHOR.filterNot { it.isWhitespace() }, "")
    val second = parseCounter(rest) ?: return first
    // "1/4" sometimes turns into "v4" with the anchor, and that says nothing against a complete reading.
    if (first?.total != null && second.total == null) return first
    return second.takeIf { first == null || first == second }
}

/** A word on the screen and its centre. */
data class Word(val text: String, val at: Spot)

/** The button that says Respawn, in the Roblox menu or in its question, but never the one that says Don't Respawn. */
fun respawnButton(lines: List<List<Word>>): Spot? = lines.firstNotNullOfOrNull { line ->
    line.withIndex().firstOrNull { (i, word) ->
        word.text == "Respawn" && line.getOrNull(i - 1)?.text?.startsWith("Don") != true
    }?.value?.at
}

/** False for "0 DPS", true for any other number, null when it can't be read. */
fun hitting(dps: String): Boolean? =
    Regex("""(\S+) ?DPS""").find(dps)?.groupValues?.get(1)?.let { it != "0" && !it.equals("O", true) }

/** True for "Are you sure you want to respawn your character?" */
fun asksToRespawn(lines: List<List<Word>>) = lines.flatten().any { it.text == "sure" }

/** True for the screens after a won raid, false for the ones after a lost raid, null for anything else. */
fun raidWon(lines: List<List<Word>>): Boolean? {
    val text = lines.joinToString("\n") { line -> line.joinToString(" ") { it.text } }.lowercase()
    return when {
        // On a phone Melcro's own bar covers the end of "Raid Completed".
        listOf("victory", "items obtained", "raid comp").any { it in text } -> true
        "out of time" in text || ("retry" in text && "return" in text) -> false
        else -> null
    }
}

/** True for "Retry Raid? You will restart from the first stage." */
fun asksToRetry(lines: List<List<Word>>) = question(lines) != null

private fun question(lines: List<List<Word>>) =
    lines.firstOrNull { it.size > 1 && it[0].text == "Retry" && it[1].text.startsWith("Raid") }?.first()?.at

/**
 * What to press after a raid to play it again: the items that were just won, the answer to "Retry Raid?", Retry, or
 * Results. Never a chest, because the big one costs a key.
 */
fun retryButton(lines: List<List<Word>>): Spot? {
    val words = lines.flatten()
    words.firstOrNull { it.text.startsWith("continue") }?.let { return it.at }
    val retries = words.filter { it.text == "Retry" }.map { it.at }
    // Behind the question, the Retry button of the results can still be read.
    question(lines)?.let { asked -> return retries.filter { it.y > asked.y }.minByOrNull { it.y } }
    return retries.firstOrNull() ?: resultsButton(lines)
}

/** The button that is all that is left of a finished raid once "VICTORY" is gone. */
fun resultsButton(lines: List<List<Word>>): Spot? = lines.flatten().firstOrNull { it.text == "Results" }?.at

/** Words show the recognizer which way up the digits are, and "25" makes it expect more of them. */
const val ANCHOR = "Level 25"

private fun fixLookalikes(text: String) = text.map { LOOKALIKES[it] ?: it }.joinToString("")

private val COUNTER = Regex("""(\d+)(?:\s*/\s*(\d+))?""")
private val LOOKALIKES = mapOf('O' to '0', 'o' to '0', 'I' to '1', 'l' to '1', '|' to '1')

enum class Toggle { ON, OFF, UNKNOWN }

/**
 * Says ON or OFF only when [now] is close to one reference picture and clearly further from the other.
 * All three are the same number of RGB pixels.
 */
fun classify(now: IntArray, on: IntArray, off: IntArray): Toggle {
    val toOn = difference(now, on)
    val toOff = difference(now, off)
    if (min(toOn, toOff) > MAX_DIFFERENCE) return Toggle.UNKNOWN
    return when {
        toOn < toOff * CLEARLY_CLOSER -> Toggle.ON
        toOff < toOn * CLEARLY_CLOSER -> Toggle.OFF
        else -> Toggle.UNKNOWN
    }
}

/** 0 for identical pictures, 1 for black against white. */
private fun difference(a: IntArray, b: IntArray): Float {
    require(a.size == b.size)
    var sum = 0L
    for (i in a.indices) for (shift in intArrayOf(0, 8, 16)) {
        sum += abs((a[i] shr shift and 0xFF) - (b[i] shr shift and 0xFF))
    }
    return sum / (a.size * 3 * 255f)
}

// Measured in the game: ON and OFF differ by 0.16, and the ground where the button is missing is 0.12 or more from both.
private const val MAX_DIFFERENCE = 0.08f
private const val CLEARLY_CLOSER = 0.6f
