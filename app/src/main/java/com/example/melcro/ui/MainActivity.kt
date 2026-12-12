package com.example.melcro

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    private val store by lazy { Store(this) }
    private val reader by lazy { ScreenReader(store) }
    private var resumes by mutableIntStateOf(0)
    private val raids by lazy { RaidStore(this) }
    private var page by mutableStateOf(Page.GAMES)
    private val askToCapture = registerForActivityResult(StartActivityForResult()) { answer ->
        answer.data?.takeIf { answer.resultCode == RESULT_OK }?.let { CaptureService.start(this, it) }
    }

    override fun onResume() {
        super.onResume()
        resumes++
    }

    private fun open(newPage: Page) {
        page = newPage
        requestedOrientation = when (newPage) {
            Page.CALIBRATE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun turnOnCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        askToCapture.launch(
            // Otherwise Android 14 offers to share a single app, which would not line up with the touches.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addBuiltIn(this, raids, store)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            MaterialTheme(colorScheme = MelcroColors) {
                Surface(Modifier.fillMaxSize()) {
                    val connected by MacroService.connected.collectAsState()
                    val capturing by CaptureService.running.collectAsState()
                    BackHandler(page != Page.GAMES) { open(page.parent) }
                    val goBack = { open(page.parent) }
                    var generous by remember { mutableStateOf(store.generousTeam) }
                    when (page) {
                        Page.GAMES -> GamesScreen(remember(resumes) { raids.raids().size }) { open(Page.MACROS) }
                        Page.MACROS -> MacrosScreen(
                            raids,
                            resumes,
                            play = { raids.chosen = it; open(if (raids.guideRead) Page.PLAY else Page.GUIDE) },
                            edit = { raids.chosen = it; open(Page.EDIT) },
                            calibrate = { open(Page.CALIBRATE) },
                            cards = { open(Page.CARDS) },
                            log = { open(Page.LOG) },
                            close = goBack,
                        )
                        Page.PLAY -> {
                            // Read again after a visit to the game, because Paths can choose another raid.
                            val raid = remember(resumes) { raids.chosen }
                            PlayScreen(
                                raid = raid,
                                problems = remember(resumes) { setupProblems(raid, raids, store) },
                                connected = connected,
                                capturing = capturing,
                                toggleCapture = { if (capturing) CaptureService.stop(this) else turnOnCapture() },
                                openSettings = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                                openRoblox = packageManager.getLaunchIntentForPackage(ROBLOX)
                                    ?.let { { startActivity(it) } },
                                generous = generous,
                                setGenerous = { generous = it; store.generousTeam = it },
                                guide = { open(Page.GUIDE) },
                                edit = { open(Page.EDIT) },
                                close = goBack,
                            )
                        }
                        Page.GUIDE -> GuideScreen(done = { raids.guideRead = true; open(Page.PLAY) }, close = goBack)
                        Page.EDIT -> EditRaidScreen(raids, deleted = { open(Page.MACROS) }, close = goBack)
                        Page.CALIBRATE -> CalibrationScreen(store, reader, resumes, goBack)
                        Page.CARDS -> CardsScreen(raids, goBack)
                        Page.LOG -> LogScreen(remember { RunLog(this) }, goBack)
                    }
                }
            }
        }
    }
}

private enum class Page { GAMES, MACROS, GUIDE, PLAY, EDIT, CALIBRATE, CARDS, LOG }

private val Page.parent
    get() = when (this) {
        Page.GAMES, Page.MACROS -> Page.GAMES
        Page.EDIT -> Page.PLAY
        Page.GUIDE, Page.PLAY, Page.CALIBRATE, Page.CARDS, Page.LOG -> Page.MACROS
    }
