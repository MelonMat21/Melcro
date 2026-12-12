package com.example.melcro

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import java.io.IOException

/** Changes the chosen raid. Its paths are made in the game. */
@Composable
fun EditRaidScreen(store: RaidStore, deleted: () -> Unit, close: () -> Unit) {
    var raid by remember { mutableStateOf(store.chosen ?: store.add()) }
    var deleting by remember { mutableStateOf(false) }
    fun change(changed: Raid) {
        store.save(changed)
        raid = changed
    }

    ScreenPage("Edit raid", close) {
        OutlinedTextField(
            raid.name, { change(raid.copy(name = it)) }, Modifier.fillMaxWidth(),
            label = { Text("Name") }, singleLine = true,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            val count = raid.sections
            Text("Sections: $count", Modifier.weight(1f))
            TextButton({ change(raid.copy(sections = count - 1)) }, enabled = count - 1 in Raid.SECTIONS) {
                Text("Fewer")
            }
            TextButton({ change(raid.copy(sections = count + 1)) }, enabled = count + 1 in Raid.SECTIONS) {
                Text("More")
            }
        }
        SectionTitle("Way forward after a reset")
        Text("Seen from the camera. Tap to change it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Turn("Stages", raid.stageTurn) { change(raid.copy(stageTurn = it)) }
        Turn("Boss", raid.bossTurn) { change(raid.copy(bossTurn = it)) }
        SectionTitle("Paths")
        Text(
            "Join the raid in Roblox and press Paths on the floating bar.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LinkButton("Delete this raid", { deleting = true }, MaterialTheme.colorScheme.error)
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete ${raid.name}?") },
            text = { Text("All of its paths are deleted too. This can't be undone.") },
            confirmButton = { TextButton({ store.delete(raid); deleted() }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = false }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Turn(what: String, degrees: Int, change: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(what, Modifier.weight(1f))
        OutlinedButton({ change((degrees + 90) % 360) }) { Text(direction(degrees.toFloat())) }
    }
}

/** Imports all of [files] or none of them, and says what happened. */
fun importRecordings(context: Context, store: RaidStore, files: List<Uri>): String {
    val found = mutableMapOf<Int, Step.Keys>()
    for (file in files) {
        val resolver = context.contentResolver
        val name = resolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()
        val part = recordingPart(name) ?: return "Nothing imported. $name is not a raid section or the boss."
        if (part in found) return "Nothing imported. ${Raid.partName(part)} was picked twice."
        found[part] = try {
            parseRecording(resolver.openInputStream(file)?.use { it.reader().readText() }.orEmpty())
        } catch (e: IllegalArgumentException) {
            return "Nothing imported. $name: ${e.message}."
        } catch (_: IOException) {
            return "Nothing imported. $name could not be opened."
        }
    }
    val raid = store.import(found)
    // The way forward after a reset differs per raid, and the default only fits Marines.
    return "Added \"${raid.name}\" with ${found.keys.sorted().joinToString { Raid.partName(it) }}. " +
        "Before you play it, set its way forward after a reset in Edit raid."
}
