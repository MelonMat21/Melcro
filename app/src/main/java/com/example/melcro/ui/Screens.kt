package com.example.melcro

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

val MelcroColors = darkColorScheme(
    primary = Color(0xFFFFA04D),
    onPrimary = Color(0xFF2B1400),
    background = Color(0xFF111318),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFECEDF2),
    onSurfaceVariant = Color(0xFFB0B4C0),
    surfaceContainer = Color(0xFF1D2028),
    outline = Color(0xFF5A6070),
)
private val Good = Color(0xFF6FD08C)

@Composable
fun GamesScreen(macros: Int, open: () -> Unit) = ScreenPage("Melcro") {
    SectionTitle("Pick a game")
    LinkCard("Anime Champions X", if (macros == 1) "1 macro" else "$macros macros", onClick = open)
}

/** Everything Melcro can do in Anime Champions X. */
@Composable
fun MacrosScreen(
    store: RaidStore,
    resumes: Int,
    play: (Raid) -> Unit,
    edit: (Raid) -> Unit,
    calibrate: () -> Unit,
    cards: () -> Unit,
    log: () -> Unit,
    close: () -> Unit,
) {
    var raids by remember(resumes) { mutableStateOf(store.raids()) }
    var message by remember { mutableStateOf("") }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) {
            message = importRecordings(context, store, files)
            raids = store.raids()
        }
    }
    ScreenPage("Anime Champions X", close) {
        SectionTitle("Raids")
        for (raid in raids) LinkCard(raid.name, "${raid.sections} sections and a boss") { play(raid) }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            LinkButton("Add a raid", { edit(store.add()) })
            LinkButton("Import PC recordings", { picker.launch(arrayOf("*/*")) })
        }
        if (message.isNotEmpty()) Text(message)
        SectionTitle("Setup")
        LinkCard("Calibrate", "Show Melcro where things are on the screen", onClick = calibrate)
        LinkCard("Cards", "Which cards to pick after a stage", onClick = cards)
        LinkCard("Log", "What happened in the last runs", onClick = log)
    }
}

/** Gets [raid] ready to run. The run itself is started in the game. */
@Composable
fun PlayScreen(
    raid: Raid?,
    problems: List<String>,
    connected: Boolean,
    capturing: Boolean,
    toggleCapture: () -> Unit,
    openSettings: () -> Unit,
    openRoblox: (() -> Unit)?,
    generous: Boolean,
    setGenerous: (Boolean) -> Unit,
    guide: () -> Unit,
    edit: () -> Unit,
    close: () -> Unit,
) = ScreenPage(raid?.name ?: "No raid", close) {
    SectionTitle("Ready?")
    Check(
        connected, "Touch control",
        "Lets Melcro touch the screen, only while Roblox is in front and after you press Start. If Android says the " +
            "setting is restricted, open Melcro's App info, tap the three dots and choose \"Allow restricted settings\".",
    ) { if (!connected) Button(openSettings) { Text("Turn on") } }
    Check(
        capturing, "Screen reading",
        "Lets Melcro read the game. Pictures are only saved when you press Snap, and nothing leaves this device.",
    ) {
        if (capturing) OutlinedButton(toggleCapture) { Text("Turn off") } else Button(toggleCapture) { Text("Turn on") }
    }
    if (problems.isEmpty()) Check(true, "Raid set up") else for (problem in problems) Check(false, problem)

    SectionTitle("In the game")
    Text("1. In the Roblox menu, set Camera Mode to Classic. You only need to do this once.")
    Text("2. Open ${raid?.name ?: "the raid"} in the raid menu and turn \"With key\" off.")
    Text("3. Start the raid, then press Start on the floating bar right away.")
    Text("4. Keep the phone on a charger and don't switch apps. Melcro repeats the raid until you press Stop.")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Generous team for the chest", style = MaterialTheme.typography.titleMedium)
            Text(
                "Switches to Team 2 before the chest and back to Team 1 for the next raid. Set up both teams in " +
                    "Champions > Teams first, and keep Team 1 on when you start. Measured on 20:9 phones only.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
        }
        Switch(generous, setGenerous)
    }
    LinkButton("Read the full guide", guide)

    if (openRoblox != null) {
        Button(openRoblox, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = connected && capturing) {
            Text("Open Roblox", style = MaterialTheme.typography.titleMedium)
        }
        // Paths and Snap don't need everything to be ready.
        if (!connected || !capturing) LinkButton("Open Roblox anyway", openRoblox)
    } else {
        Text("Roblox isn't installed on this device.", color = MaterialTheme.colorScheme.error)
    }
    if (raid != null) LinkButton("Edit this raid", edit)
}

@Composable
fun ScreenPage(title: String, close: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            if (close != null) LinkButton("Back", close)
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            content()
        }
    }
}

@Composable
fun SectionTitle(text: String) = Text(
    text, Modifier.padding(top = 12.dp).semantics { heading() },
    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall,
)

/** A text button that lines up with the text around it. */
@Composable
fun LinkButton(text: String, onClick: () -> Unit, color: Color = MaterialTheme.colorScheme.primary) = TextButton(
    // The usual minimum width would centre short words.
    onClick, Modifier.defaultMinSize(minWidth = 1.dp), contentPadding = PaddingValues(vertical = 8.dp),
) { Text(text, color = color) }

@Composable
private fun LinkCard(title: String, about: String, onClick: () -> Unit) {
    Surface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(about, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                "›", Modifier.clearAndSetSemantics {},
                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.headlineSmall,
            )
        }
    }
}

/** One thing that has to be [done]. Says [why] only while it isn't. */
@Composable
private fun Check(done: Boolean, what: String, why: String = "", button: @Composable () -> Unit = {}) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(what, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (done) "Ready" else "Not ready",
                        color = if (done) Good else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                button()
            }
            if (!done && why.isNotEmpty()) {
                Text(why, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
