package com.example.melcro

import kotlin.math.min

/** The order the macro starts with, best first. It can be changed in the app. */
val DEFAULT_CARDS = listOf(
    "Elemental Fury", "Overload", "Overdose", "Double Dose", "No Respite", "Showdown", "Steady Footing",
    "Giant Slayer", "Grievous Wounds", "Second Wind", "Shackles", "Mend", "Finisher", "Triage", "Quickcast",
    "Behind the Shield", "Killer Instinct",
)

/** The entry of [names] that [read] must be, allowing for a few misread letters. Null if it isn't clearly one. */
fun matchName(read: String, names: List<String>): String? {
    val text = letters(read)
    val close = names.map { it to distance(text, letters(it)) }.filter { (name, off) -> off <= letters(name).length / 4 }
    val best = close.minOfOrNull { it.second } ?: return null
    return close.singleOrNull { it.second == best }?.first
}

/** True when [read] is one of [names], or a misreading of one, or two of them run together. */
fun isAnyOf(read: String, names: Collection<String>): Boolean {
    val text = letters(read)
    if (text.isEmpty()) return false
    return names.map(::letters).filter { it.length >= 3 }.any { name ->
        text in name || name in text || distance(text, name) <= name.length / 3
    }
}

private fun letters(text: String) = text.lowercase().filter { it.isLetter() }

/** How many letters have to be added, removed or changed to turn [a] into [b]. */
private fun distance(a: String, b: String): Int {
    var row = IntArray(b.length + 1) { it }
    for (i in a.indices) {
        val next = IntArray(b.length + 1)
        next[0] = i + 1
        for (j in b.indices) next[j + 1] = min(min(next[j], row[j + 1]) + 1, row[j] + if (a[i] == b[j]) 0 else 1)
        row = next
    }
    return row[b.length]
}
