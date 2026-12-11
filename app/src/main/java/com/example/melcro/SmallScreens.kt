package com.example.melcro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The order in which cards are picked. */
@Composable
fun CardsScreen(store: RaidStore, close: () -> Unit) {
    var cards by remember { mutableStateOf(store.cards) }
    var newCard by remember { mutableStateOf("") }

    fun change(changed: List<String>) {
        store.cards = changed
        cards = changed
    }
    fun move(from: Int, by: Int) = change(cards.toMutableList().apply { add(from + by, removeAt(from)) })

    Column(Modifier.safeDrawingPadding().padding(24.dp), Arrangement.spacedBy(8.dp)) {
        TextButton(close) { Text("Back") }
        Text("Cards", style = MaterialTheme.typography.headlineMedium)
        Text("Best first. Of the two cards offered, Melcro picks the one that's higher in this list.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(newCard, { newCard = it }, Modifier.weight(1f), label = { Text("New card") }, singleLine = true)
            val name = newCard.trim()
            TextButton(
                { change(listOf(name) + cards); newCard = "" },
                enabled = name.any { it.isLetter() } && cards.none { it.equals(name, ignoreCase = true) },
            ) { Text("Add") }
        }
        LazyColumn(Modifier.weight(1f)) {
            // No keys: with them the list scrolls along with a moved card, and the next tap lands on the wrong row.
            itemsIndexed(cards) { i, card ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}. $card", Modifier.weight(1f))
                    TextButton(
                        { move(i, -1) }, Modifier.semantics { contentDescription = "Move $card up" }, enabled = i > 0,
                    ) { Text("▲") }
                    TextButton(
                        { move(i, 1) }, Modifier.semantics { contentDescription = "Move $card down" },
                        enabled = i < cards.lastIndex,
                    ) { Text("▼") }
                    TextButton(
                        { change(cards - card) }, Modifier.semantics { contentDescription = "Remove $card" },
                    ) { Text("Remove") }
                }
            }
        }
    }
}

@Composable
fun LogScreen(log: RunLog, close: () -> Unit) {
    val lines = remember { log.latest() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.spacedBy(8.dp)) {
        TextButton(close) { Text("Back") }
        Text("Log", style = MaterialTheme.typography.headlineMedium)
        if (lines.isEmpty()) Text("Nothing yet. Every raid run is written down here, newest first.")
        LazyColumn(Modifier.weight(1f)) { items(lines) { Text(it, style = MaterialTheme.typography.bodySmall) } }
    }
}
