package com.example.melcro

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
    // The sword icon in front of the number can be read as a symbol, like "&0".
    Regex("""(\S+) ?DPS""").find(dps)?.groupValues?.get(1)?.filter { it.isLetterOrDigit() }
        ?.let { it != "0" && !it.equals("O", true) }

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

/**
 * The top left corner of the [size] x [size] square in [region] ([width] pixels wide) that looks most like [on] or
 * [off], or null when nothing there looks like either.
 */
fun findToggle(region: IntArray, width: Int, on: IntArray, off: IntArray, size: Int): Pair<Int, Int>? {
    val height = region.size / width
    var best: Pair<Int, Int>? = null
    var bestDifference = MAX_DIFFERENCE
    val square = IntArray(size * size)
    for (top in 0..height - size) for (left in 0..width - size) {
        for (y in 0 until size) System.arraycopy(region, (top + y) * width + left, square, y * size, size)
        val difference = min(difference(square, on), difference(square, off))
        if (difference < bestDifference) {
            bestDifference = difference
            best = left to top
        }
    }
    return best
}

/**
 * 0 for identical pictures, 1 for black against white. Square pictures are compared only inside their circle, because
 * the button is round and the ground in the corners changes from arena to arena.
 */
private fun difference(a: IntArray, b: IntArray): Float {
    require(a.size == b.size)
    val side = sqrt(a.size.toFloat()).toInt()
    val round = side * side == a.size
    val radius = side / 2f
    var sum = 0L
    var count = 0
    for (i in a.indices) {
        if (round && hypot(i % side + 0.5f - radius, i / side + 0.5f - radius) > radius) continue
        count++
        for (shift in intArrayOf(0, 8, 16)) sum += abs((a[i] shr shift and 0xFF) - (b[i] shr shift and 0xFF))
    }
    return sum / (count * 3 * 255f)
}

// Measured in the game: ON and OFF differ by 0.16, and the ground where the button is missing is 0.12 or more from both.
private const val MAX_DIFFERENCE = 0.08f
private const val CLEARLY_CLOSER = 0.6f

/**
 * The middle of each team row's number in the Teams list, row 1 first; empty without the list.
 * The numbers are the leftmost column of light-blue digit-sized shapes. A thin first one is the 1; without
 * it, row 1 was hidden (by Melcro's own bar) and is put one row-gap above row 2.
 */
fun teamRows(pixels: IntArray, width: Int): List<Pair<Int, Int>> {
    val height = pixels.size / width
    fun lit(i: Int): Boolean {
        val r = pixels[i] shr 16 and 0xFF
        val g = pixels[i] shr 8 and 0xFF
        val b = pixels[i] and 0xFF
        return b > 180 && g > 150 && r in 101..199 && b - r > 40
    }
    val seen = BooleanArray(pixels.size)
    // One plain stack for every shape, so slower phones don't spend time making objects.
    val stack = IntArray(pixels.size)
    val digits = mutableListOf<IntArray>() // middle x, middle y, width, height
    for (start in pixels.indices) {
        if (seen[start] || !lit(start)) continue
        var left = width; var right = 0; var top = height; var bottom = 0; var count = 0
        var size = 0
        stack[size++] = start
        seen[start] = true
        while (size > 0) {
            val i = stack[--size]
            val x = i % width
            val y = i / width
            count++
            left = min(left, x); right = max(right, x); top = min(top, y); bottom = max(bottom, y)
            for (n in intArrayOf(if (x > 0) i - 1 else -1, if (x < width - 1) i + 1 else -1, i - width, i + width)) {
                if (n in pixels.indices && !seen[n] && lit(n)) { seen[n] = true; stack[size++] = n }
            }
        }
        val w = right - left + 1
        val h = bottom - top + 1
        if (h in height * 15 / 1000..height * 35 / 1000 && w * 10 in h * 2..h * 9 && count * 100 > 15 * w * h) {
            digits += intArrayOf((left + right) / 2, (top + bottom) / 2, w, h)
        }
    }
    val column = digits.sortedBy { it[0] }.firstNotNullOfOrNull { first ->
        digits.filter { abs(it[0] - first[0]) <= 3 && abs(it[3] - first[3]) <= 2 }.takeIf { it.size >= 3 }
    }?.sortedBy { it[1] } ?: return emptyList()
    val rows = column.map { it[0] to it[1] }
    if (column[0][2] * 2 < column[0][3]) return rows
    return listOf(rows[0].first to 2 * rows[0].second - rows[1].second) + rows
}

/**
 * Which of [rows] (their numbers' centres, in [pixels]) has the green tick of the chosen team, or null.
 * The tick sits right of the champions, about 4.2 row heights from the number on any screen size.
 */
fun tickedRow(pixels: IntArray, width: Int, rows: List<Pair<Int, Int>>): Int? {
    if (rows.size < 2) return null
    val gap = rows[1].second - rows[0].second
    val counts = rows.map { (x, y) ->
        var count = 0
        for (py in y - gap / 4..y + gap / 4) for (px in x + gap * 4..x + gap * 45 / 10) {
            if (px !in 0 until width || py * width + px !in pixels.indices) continue
            val c = pixels[py * width + px]
            val r = c shr 16 and 0xFF
            val g = c shr 8 and 0xFF
            val b = c and 0xFF
            // Loose enough for the tick dimmed under the VICTORY banner.
            if (g > 110 && g - r > 50 && g - b > 50) count++
        }
        count
    }
    val best = counts.indices.maxBy { counts[it] }
    return best.takeIf { counts[it] > gap * gap / 200 }
}

/** Where the player stands on the screen in a raid, below the middle because the camera looks down at them. */
val PLAYER = Spot(0.5f, 0.62f)

/**
 * How many degrees right of straight ahead the nearest enemy is, from the names in [words], or null without one.
 * An enemy is a capitalised name that isn't in [team] and stands apart from the player, where the champions stay.
 * [shape] is the screen's width over its height, so that the angle is the real one on the screen.
 */
fun enemyAngle(words: List<Word>, team: Set<String>, shape: Float, player: Spot = PLAYER): Target? {
    fun across(word: Word) = (word.at.x - player.x) * shape
    fun ahead(word: Word) = player.y - word.at.y
    return words
        .filter { word -> word.text.first().isUpperCase() && word.text.count { it.isLetter() } >= 3 && !isAnyOf(word.text, team) }
        .filter { hypot(across(it), ahead(it)) > APART }
        .minByOrNull { hypot(across(it), ahead(it)) }
        ?.let { Target(it.text, Math.toDegrees(atan2(across(it), ahead(it)).toDouble()).toFloat(), hypot(across(it), ahead(it))) }
}

/** An enemy's name, how many degrees right of straight ahead it is, and how far from the player in screen heights. */
data class Target(val name: String, val angle: Float, val distance: Float) {
    override fun toString() = "$name, ${angle.roundToInt()}°"
}
private const val APART = 0.15f
