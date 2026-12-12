package com.example.melcro

import android.content.Context
import androidx.core.content.edit
import java.util.Locale
import kotlin.math.max

/**
 * A raid has one path per section, numbered from 1, and one for the boss. After a reset the camera always looks the same
 * way, and [stageTurn] and [bossTurn] are how many degrees to the right of that the way forward is. It differs per raid.
 */
data class Raid(
    val id: Long, val name: String, val sections: Int, val stageTurn: Int = 180, val bossTurn: Int = 90,
) {
    val parts get() = (1..sections) + BOSS

    companion object {
        const val BOSS = 0
        val SECTIONS = 1..10

        fun partName(part: Int) = if (part == BOSS) "Boss" else "Section $part"
    }
}

class RaidStore(context: Context) {
    private val prefs = context.getSharedPreferences("raids", Context.MODE_PRIVATE)

    /** True until anything has been saved. */
    val isNew get() = prefs.all.isEmpty()

    /** The raid that Start runs and the path editor shows. */
    var chosen: Raid?
        get() = raids().let { raids -> raids.firstOrNull { it.id == prefs.getLong("chosen", 0) } ?: raids.firstOrNull() }
        set(raid) = prefs.edit { putLong("chosen", raid?.id ?: 0) }

    /** True the first time it's asked for [name], so a built-in raid is only ever added once. */
    fun firstOffer(name: String): Boolean {
        if (prefs.getBoolean("builtIn.$name", false)) return false
        prefs.edit { putBoolean("builtIn.$name", true) }
        return true
    }

    fun pathVersion(name: String) = prefs.getInt("pathVersion.$name", 0)
    fun setPathVersion(name: String, version: Int) = prefs.edit { putInt("pathVersion.$name", version) }

    /** The guide opens by itself until it has been read once. */
    var guideRead: Boolean
        get() = prefs.getBoolean("guideRead", false)
        set(read) = prefs.edit { putBoolean("guideRead", read) }

    /** Best first. */
    var cards: List<String>
        get() = prefs.getString("cards", null)?.lines()?.filter { it.isNotEmpty() } ?: DEFAULT_CARDS
        set(names) = prefs.edit { putString("cards", names.joinToString("\n")) }

    /** Oldest first. */
    fun raids(): List<Raid> = prefs.all.mapNotNull { (key, value) ->
        val id = key.removePrefix("raid.").toLongOrNull() ?: return@mapNotNull null
        val (sections, name) = (value as String).split("\n", limit = 2)
        // Raids saved before turns existed were all Marines, which the defaults were measured in.
        val turns = prefs.getString("turns.$id", null)?.split(" ")?.map { it.toInt() }
        if (turns == null) Raid(id, name, sections.toInt()) else Raid(id, name, sections.toInt(), turns[0], turns[1])
    }.sortedBy { it.id }

    fun add(): Raid {
        val raids = raids()
        val id = max(System.currentTimeMillis(), (raids.lastOrNull()?.id ?: 0) + 1)
        return Raid(id, "Raid ${raids.size + 1}", 3).also(::save)
    }

    /** Makes a new raid, so no path that already exists is replaced. */
    fun import(recordings: Map<Int, Step.Keys>): Raid {
        val sections = recordings.keys.max().coerceAtLeast(1)
        return add().copy(name = "PC recordings", sections = sections).also { raid ->
            save(raid)
            for ((part, step) in recordings) if (step.ms > 0) setPath(raid, part, listOf(step))
        }
    }

    fun save(raid: Raid) = prefs.edit {
        putString("raid.${raid.id}", "${raid.sections}\n${raid.name}")
        putString("turns.${raid.id}", "${raid.stageTurn} ${raid.bossTurn}")
    }

    fun delete(raid: Raid) = prefs.edit {
        remove("raid.${raid.id}")
        remove("turns.${raid.id}")
        (Raid.SECTIONS + Raid.BOSS).forEach { remove(pathKey(raid, it)) }
    }

    fun path(raid: Raid, part: Int): List<Step> = decodePath(prefs.getString(pathKey(raid, part), null).orEmpty())

    fun setPath(raid: Raid, part: Int, steps: List<Step>) = prefs.edit {
        putString(pathKey(raid, part), encodePath(steps))
    }

    private fun pathKey(raid: Raid, part: Int) = "path.${raid.id}.$part"
}

/** One step per line, for example "move 90.0 1500". */
fun encodePath(steps: List<Step>) = steps.joinToString("\n") {
    when (it) {
        is Step.Move -> "move ${it.angle} ${it.ms}"
        is Step.Wait -> "wait ${it.ms}"
        is Step.Tap -> "tap ${it.at.x} ${it.at.y}"
        is Step.Swipe -> "swipe ${it.from.x} ${it.from.y} ${it.to.x} ${it.to.y} ${it.ms}"
        is Step.Keys -> "keys ${it.ms} ${it.time}" + it.presses.joinToString("") { p -> " ${p.key}:${p.at}:${p.ms}" }
    }
}

fun decodePath(text: String): List<Step> = text.lines().filter { it.isNotEmpty() }.map { line ->
    val words = line.split(" ")
    fun spot(at: Int) = Spot(words[at].toFloat(), words[at + 1].toFloat())
    when (words[0]) {
        "move" -> Step.Move(words[1].toFloat(), words[2].toLong())
        "wait" -> Step.Wait(words[1].toLong())
        "tap" -> Step.Tap(spot(1))
        "swipe" -> Step.Swipe(spot(1), spot(3), words[5].toLong())
        "keys" -> Step.Keys(
            words.drop(3).map { press ->
                val (key, at, ms) = press.split(":")
                Press(PcKey.valueOf(key), at.toLong(), ms.toLong())
            },
            words[1].toLong(), words[2].toInt(),
        )
        else -> error("Unknown step: $line")
    }
}

fun Step.label(): String = when (this) {
    is Step.Move -> "Walk ${direction(angle)}, ${seconds(ms)}"
    is Step.Wait -> "Wait ${seconds(ms)}"
    is Step.Tap -> "Tap at ${percent(at)}"
    is Step.Swipe -> "Swipe ${percent(from)} to ${percent(to)}, ${seconds(ms)}"
    is Step.Keys -> "PC recording, ${seconds(ms * time / 100)} ($time% of the PC time)"
}

/** The same step lasting [change] ms longer, within what makes sense for it. A tap has no length. */
fun Step.longer(change: Long): Step = when (this) {
    is Step.Move -> copy(ms = (ms + change).coerceIn(100, 60_000))
    is Step.Wait -> copy(ms = (ms + change).coerceIn(100, 60_000))
    // Stop has to wait for a swipe to finish, so it can't be long.
    is Step.Swipe -> copy(ms = (ms + change).coerceIn(100, 3_000))
    is Step.Tap, is Step.Keys -> this
}

fun turned(angle: Float, by: Float) = (angle + by + 360) % 360

val DIRECTIONS = listOf(
    0f to "forward", 45f to "forward right", 90f to "right", 135f to "back right",
    180f to "back", 225f to "back left", 270f to "left", 315f to "forward left",
)

fun direction(angle: Float) = DIRECTIONS.firstOrNull { it.first == angle }?.second ?: "at ${angle.toInt()}°"

private fun seconds(ms: Long) = String.format(Locale.US, "%.1f s", ms / 1000f)

private fun percent(at: Spot) = "${(at.x * 100).toInt()}%, ${(at.y * 100).toInt()}%"
