package com.example.melcro

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.min

/** Drag a box around each item on a screenshot of the game. [shotsKey] changes when there may be new screenshots. */
@Composable
fun CalibrationScreen(store: Store, reader: ScreenReader, shotsKey: Int, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val shots = remember(shotsKey) { store.shots() }
    var index by remember(shotsKey) { mutableIntStateOf(0) }
    val shot = remember(shots, index) { shots.getOrNull(index)?.let(Store::load) }
    var selected by remember { mutableStateOf(Mark.JOYSTICK) }
    val areas = remember {
        mutableStateMapOf<Mark, Area>().apply { Mark.entries.forEach { m -> store.area(m)?.let { put(m, it) } } }
    }
    val results = remember(shot) { mutableStateMapOf<Mark, String>() }

    fun mark(mark: Mark, area: Area?) {
        store.setArea(mark, area)
        store.area(mark)?.let { areas[mark] = it } ?: areas.remove(mark)
        results.remove(mark)
    }

    if (shot == null) {
        Column(Modifier.safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("No screenshots yet", style = MaterialTheme.typography.titleLarge)
            Text("Turn on screen reading, open Roblox and press Snap on the floating bar. Then come back here.")
            OutlinedButton(close) { Text("Back") }
        }
        return
    }

    Row(Modifier.fillMaxSize().safeDrawingPadding()) {
        Marker(shot, areas, selected, Modifier.weight(1f).fillMaxHeight()) { mark(selected, it) }
        Column(Modifier.width(280.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(close) { Text("Back") }
                TextButton({ index++ }, enabled = index < shots.lastIndex) { Text("Older") }
                TextButton({ index-- }, enabled = index > 0) { Text("Newer") }
            }
            Text(
                "Screenshot ${index + 1} of ${shots.size}. Pick an item, then drag a box around it. Pinch to zoom.",
                Modifier.padding(8.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            for (mark in Mark.entries) {
                val area = areas[mark]
                MarkRow(mark, area != null, mark == selected, results[mark], { selected = mark }) {
                    scope.launch { results[mark] = reader.describe(mark, shot) }
                }
                if (mark == selected && area != null) {
                    Image(
                        remember(shot, area) { shot.crop(area).asImageBitmap() },
                        "What is inside the box",
                        Modifier.fillMaxWidth().height(72.dp).padding(4.dp),
                    )
                    if (mark.kind == Kind.TOGGLE) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (state in listOf(Toggle.ON, Toggle.OFF)) {
                            OutlinedButton({
                                scope.launch {
                                    store.setReference(state, shot.crop(area))
                                    results[mark] = "saved as $state"
                                }
                            }) { Text("This is $state") }
                        }
                    }
                    if (area != mark.default) TextButton({ mark(mark, null) }) {
                        Text(if (mark.default == null) "Remove box" else "Back to default")
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkRow(
    mark: Mark, marked: Boolean, selected: Boolean, result: String?, select: () -> Unit, test: () -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = select),
        shape = MaterialTheme.shapes.small,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
    ) {
        Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(mark.label)
                Text(result ?: if (marked) "marked" else "not marked", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(test, enabled = marked) { Text("Test") }
        }
    }
}

/** The screenshot with its boxes. One finger draws a box, two fingers zoom and move. */
@Composable
private fun Marker(
    shot: Bitmap, areas: Map<Mark, Area>, selected: Mark, modifier: Modifier, onMarked: (Area) -> Unit,
) {
    val image = remember(shot) { shot.asImageBitmap() }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var draft by remember { mutableStateOf<Area?>(null) }

    fun drawnSize(view: Size): Size {
        val scale = min(view.width / shot.width, view.height / shot.height) * zoom
        return Size(shot.width * scale, shot.height * scale)
    }

    Canvas(
        modifier.clipToBounds().pointerInput(shot, selected) {
            val view = Size(size.width.toFloat(), size.height.toFloat())
            fun spot(at: Offset): Spot {
                val drawn = drawnSize(view)
                return Spot((at.x - pan.x) / drawn.width, (at.y - pan.y) / drawn.height)
            }
            awaitEachGesture {
                val start = spot(awaitFirstDown().position)
                var zooming = false
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) {
                        zooming = true
                        draft = null
                        val centre = event.calculateCentroid(useCurrent = false)
                        val newZoom = (zoom * event.calculateZoom()).coerceIn(1f, 8f)
                        val moved = centre + event.calculatePan() - (centre - pan) * (newZoom / zoom)
                        zoom = newZoom
                        val drawn = drawnSize(view)
                        pan = Offset(
                            moved.x.coerceIn(min(0f, view.width - drawn.width), 0f),
                            moved.y.coerceIn(min(0f, view.height - drawn.height), 0f),
                        )
                    } else if (!zooming) {
                        draft = Area.between(start, spot(event.changes.first().position))
                    }
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
                // Anything smaller is a stray tap, not a box.
                draft?.takeIf { it.width * shot.width >= 8 && it.height * shot.height >= 8 }?.let(onMarked)
                draft = null
            }
        },
    ) {
        val drawn = drawnSize(size)
        drawImage(
            image,
            dstOffset = IntOffset(pan.x.toInt(), pan.y.toInt()),
            dstSize = IntSize(drawn.width.toInt(), drawn.height.toInt()),
        )
        fun box(area: Area, color: Color, width: Float) = drawRect(
            color,
            pan + Offset(area.left * drawn.width, area.top * drawn.height),
            Size(area.width * drawn.width, area.height * drawn.height),
            style = Stroke(width),
        )
        areas.forEach { (mark, area) -> if (mark != selected) box(area, Color.White, 1.dp.toPx()) }
        (draft ?: areas[selected])?.let { box(it, Color.Yellow, 2.dp.toPx()) }
    }
}
