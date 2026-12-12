package com.example.melcro

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Everything to do before a raid. GUIDE.md is the longer version of this. */
@Composable
fun GuideScreen(done: () -> Unit, close: () -> Unit) = ScreenPage("Before you start", close) {
    Steps(
        "Set up once",
        "Set Camera Mode to Classic" to "It's in the Roblox menu, under Settings. Otherwise your character walks the wrong way.",
        "Use the game in English" to "Melcro reads the words on the screen.",
        "Beat the raid once yourself" to "Your champions have to be strong enough for the tier you pick.",
    )
    Steps(
        "Every session",
        "Connect a wall charger" to "A PC cable is too weak for a long session.",
        "Turn on Do Not Disturb" to "Calls and notifications can cover the game.",
        "Turn on Screen reading" to "Share the entire screen. You need to do this again after the phone locks.",
    )
    Steps(
        "Start the raid",
        "Pick the same raid in the game" to "It has to be the one you picked in Melcro.",
        "Turn \"With key\" off" to "It turns itself on again every time, and it uses up your keys.",
        "Press Start on the floating bar" to "Do it as soon as the raid loads. Don't move or turn the camera first.",
        "Watch the first raid to the end" to "If the bar says \"Raids won: 1\", you can leave it.",
    )
    Steps(
        "While it runs",
        "Leave the phone alone" to "Don't lock it, switch apps or touch the game. Press Pause or Stop on the bar first.",
    )
    Button(done, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text("Got it", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Steps(title: String, vararg steps: Pair<String, String>) {
    SectionTitle(title)
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp)) {
            steps.forEachIndexed { i, (what, why) ->
                Row {
                    Text(
                        "${i + 1}", Modifier.width(28.dp),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium,
                    )
                    Column {
                        Text(what, style = MaterialTheme.typography.titleMedium)
                        Text(why, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
