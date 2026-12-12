package com.example.melcro

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Edits the path of one raid section at a time and saves every change straight away. No menus or dialogs, because
 * those need an activity. [pick] asks for a place on the screen and gives where the finger went down and up.
 */
@Composable
fun PathEditor(
    store: RaidStore,
    openings: Int,
    message: String,
    play: (List<Step>) -> Unit,
    pick: (String, (Spot, Spot) -> Unit) -> Unit,
    close: () -> Unit,
) = MaterialTheme(colorScheme = darkColorScheme()) {
    var raids by remember(openings) { mutableStateOf(store.raids()) }
    var wantedPart by remember { mutableIntStateOf(1) }
    var raid by remember(openings) { mutableStateOf(store.chosen) }

    Surface(
        Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(message.ifEmpty { "Paths" }, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1)
                TextButton(close) { Text("Close") }
            }
            val shown = raid
            if (shown == null) {
                Text("No raids yet. You can name them and set their sections in Melcro.", Modifier.padding(8.dp))
                Button({ store.add(); raids = store.raids(); raid = store.chosen }) { Text("Add a raid") }
            } else {
                val part = if (wantedPart in shown.parts) wantedPart else 1
                Row {
                    Chooser("raid", raids, shown, { it.name }, Modifier.weight(1f)) { store.chosen = it; raid = it }
                    Chooser("section", shown.parts, part, Raid::partName, Modifier.weight(1f)) { wantedPart = it }
                }
                // Two empty paths are equal, so without the key the steps just added would show up in the next section too.
                key(shown, part, openings) {
                    Steps(remember { store.path(shown, part) }, { store.setPath(shown, part, it) }, play, pick)
                }
            }
        }
    }
}

@Composable
private fun <T> Chooser(
    what: String, options: List<T>, chosen: T, name: (T) -> String, modifier: Modifier, choose: (T) -> Unit,
) {
    val index = options.indexOf(chosen)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Key("‹", "Previous $what", index > 0) { choose(options[index - 1]) }
        Text(
            name(chosen), Modifier.weight(1f),
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Key("›", "Next $what", index < options.lastIndex) { choose(options[index + 1]) }
    }
}

@Composable
private fun Steps(
    saved: List<Step>,
    save: (List<Step>) -> Unit,
    play: (List<Step>) -> Unit,
    pick: (String, (Spot, Spot) -> Unit) -> Unit,
) {
    var steps by remember { mutableStateOf(saved) }
    var selected by remember { mutableIntStateOf(saved.lastIndex) }
    val list = rememberLazyListState()

    fun change(newSteps: List<Step>, select: Int = selected) {
        steps = newSteps
        selected = select.coerceAtMost(newSteps.lastIndex)
        save(newSteps)
    }
    fun insert(step: Step) = change(steps.take(selected + 1) + step + steps.drop(selected + 1), selected + 1)
    fun replace(step: Step) = change(steps.mapIndexed { i, old -> if (i == selected) step else old })
    fun move(by: Int) = change(
        steps.toMutableList().apply { add(selected + by, removeAt(selected)) }, selected + by,
    )

    LaunchedEffect(selected, steps.size) {
        if (selected >= 0) list.animateScrollToItem(selected)
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Add", Modifier.padding(horizontal = 8.dp))
            Key("Walk", wide = true) { insert(Step.Move(0f, 1_000)) }
            Key("Wait", wide = true) { insert(Step.Wait(500)) }
            Key("Tap", wide = true) { pick(TAP_HINT) { at, _ -> insert(Step.Tap(at)) } }
            Key("Swipe", wide = true) { pick(SWIPE_HINT) { from, to -> insert(Step.Swipe(from, to, 500)) } }
        }
        LazyColumn(Modifier.weight(1f), list) {
            itemsIndexed(steps) { i, step ->
                Surface(
                    Modifier.fillMaxWidth().selectable(i == selected, role = Role.RadioButton) { selected = i },
                    shape = MaterialTheme.shapes.small,
                    color = if (i == selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                ) {
                    Column(Modifier.padding(horizontal = 8.dp)) {
                        Text("${i + 1}. ${step.label()}", Modifier.padding(vertical = 10.dp))
                        if (i == selected) {
                            Row {
                                Key("Play", wide = true) { play(listOf(step)) }
                                Key("Copy", "Duplicate step", wide = true) { insert(step) }
                                Key("▲", "Move step up", i > 0) { move(-1) }
                                Key("▼", "Move step down", i < steps.lastIndex) { move(1) }
                                Key("Delete", wide = true) { change(steps.filterIndexed { n, _ -> n != i }) }
                            }
                            Details(step, ::replace, pick)
                        }
                    }
                }
            }
        }
        Button({ play(steps) }, Modifier.fillMaxWidth(), enabled = steps.isNotEmpty()) { Text("Play whole path") }
    }
}

@Composable
private fun Details(step: Step, replace: (Step) -> Unit, pick: (String, (Spot, Spot) -> Unit) -> Unit) {
    if (step is Step.Move) {
        Row {
            DIRECTIONS.forEachIndexed { i, (angle, name) ->
                Key("↑↗→↘↓↙←↖"[i].toString(), "Walk $name") { replace(step.copy(angle = angle)) }
            }
        }
        Row {
            for (by in listOf(-15f, -5f, 5f, 15f)) {
                Key("%+d°".format(by.toInt()), wide = true) { replace(step.copy(angle = turned(step.angle, by))) }
            }
        }
    }
    if (step is Step.Keys) Row {
        for (by in listOf(-10, -1, 1, 10)) {
            Key("%+d%%".format(by), "%+d%% time".format(by), wide = true) { replace(step.copy(time = (step.time + by).coerceIn(20, 400))) }
        }
    }
    if (step !is Step.Tap && step !is Step.Keys) Row {
        for ((text, ms) in listOf("-1" to -1_000L, "-0.1" to -100L, "+0.1" to 100L, "+1" to 1_000L)) {
            Key("$text s", wide = true) { replace(step.longer(ms)) }
        }
    }
    if (step is Step.Tap) Key("Pick place", wide = true) { pick(TAP_HINT) { at, _ -> replace(Step.Tap(at)) } }
    if (step is Step.Swipe) Key("Pick places", wide = true) {
        pick(SWIPE_HINT) { from, to -> replace(step.copy(from = from, to = to)) }
    }
}

/** A compact button. Eight of them have to fit next to each other. */
@Composable
private fun Key(
    text: String, description: String = text, enabled: Boolean = true, wide: Boolean = false, onClick: () -> Unit,
) {
    Box(
        Modifier.height(44.dp)
            .clickable(enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = if (wide) 12.dp else 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current.copy(alpha = 0.38f),
            maxLines = 1,
        )
    }
}

private const val TAP_HINT = "Touch the place Melcro should tap"
private const val SWIPE_HINT = "Drag the way Melcro should swipe"
