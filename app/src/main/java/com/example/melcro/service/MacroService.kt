package com.example.melcro

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max

const val ROBLOX = "com.roblox.client"

class MacroService : AccessibilityService() {
    private val scope = MainScope()
    private val store by lazy { Store(this) }
    private val reader by lazy { ScreenReader(store) }
    private val runner = MacroRunner(
        GestureTouch(this), ::gameArea, { store.area(Mark.JOYSTICK)!! }, ::isReady, button = { store.area(it)!! },
    )
    private val raids by lazy { RaidStore(this) }
    private val log by lazy { RunLog(this) }
    private var controls: Controls? = null
    private var job: Job? = null
    private var reading: Job? = null
    private var recheck: Job? = null
    private var paused = false
    private var running = "Running"

    private var panel: PathPanel? = null
    private var editing = false

    /** True until a run has fully ended, so the panel never covers the game while the macro is touching it. */
    private var playing = false
    private var raiding = false

    override fun onServiceConnected() {
        controls = Controls(this, ::screen, ::start, ::togglePause, ::stop, ::snap, ::test, ::openPaths)
            .apply { setStatus("Ready") }
        panel = PathPanel(this, raids, ::gameArea, ::play) {
            editing = false
            updateVisibility()
        }
        _connected.value = true
        updateVisibility()
        scope.launch {
            CaptureService.running.collect { on ->
                if (on && job?.isActive != true) controls?.setStatus("Ready")
                if (!on && raiding) {
                    log.add("Screen reading was turned off")
                    stop()
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        updateVisibility()
        // On a busy device the window list can lag behind the last event, so look once more when things settle.
        recheck?.cancel()
        recheck = scope.launch {
            delay(RECHECK_MS)
            updateVisibility()
        }
    }

    override fun onInterrupt() = stop()

    override fun onUnbind(intent: Intent?): Boolean {
        _connected.value = false
        scope.cancel()
        controls?.remove()
        controls = null
        panel?.remove()
        panel = null
        return super.onUnbind(intent)
    }

    private fun openPaths() {
        if (playing || reading?.isActive == true) return
        controls?.setResults(null)
        panel?.opened()
        editing = true
        updateVisibility()
    }

    private fun start() {
        if (job?.isActive == true && paused) return togglePause()
        if (job?.isCompleted == false || reading?.isActive == true) return
        val raid = raids.chosen
        val problems = problems(raid)
        if (raid == null || problems.isNotEmpty()) {
            controls?.setResults(problems.joinToString("\n"))
            return
        }
        launchRun {
            raiding = true
            // The bar has to have its new size before it can be kept off the counters.
            delay(HIDE_MS)
            val game = gameArea()
            val boxes = LiveGame.keepClear(store::area).map {
                val from = game.pixels(Spot(it.left, it.top))
                val to = game.pixels(Spot(it.right, it.bottom))
                Area(from.x, from.y, to.x, to.y)
            }
            if (controls?.keepClearOf(boxes) != true) return@launchRun "The bar covers a counter"
            log.add("Starting ${raid.name}")
            val live = LiveGame(
                store, reader, runner, { CaptureService.grab()?.cropToGame() }, ::isReady,
                back = { performGlobalAction(GLOBAL_ACTION_BACK) }, log = log::add,
            )
            try {
                RaidEngine(raid, { raids.path(raid, it) }, raids.cards, live) {
                    running = it
                    log.add(it)
                }.repeat()
            } catch (stuck: Stuck) {
                log.add("Stopped: ${stuck.message}")
                controls?.setResults(stuck.message)
                "Stopped"
            }
        }
    }

    /** Everything that has to be fixed before a raid can run, in words for the user. */
    private fun problems(raid: Raid?) = buildList {
        if (!CaptureService.running.value) add("Turn on screen reading in Melcro.")
        addAll(setupProblems(raid, raids, store))
    }

    private fun play(steps: List<Step>) = launchRun {
        val ok = runner.run(steps) { running = "Step ${it + 1} of ${steps.size}" }
        if (ok) "Done" else "Touch was blocked"
    }

    /** Runs [work] with Pause and Stop in reach, and shows the status it ends with. */
    private fun launchRun(work: suspend () -> String) {
        if (job?.isActive == true) {
            if (paused) togglePause()
            return
        }
        // A stopped run may still be lifting its finger.
        if (job?.isCompleted == false) return
        // Snap and Test hide the bar for a moment, and Stop has to stay within reach.
        if (reading?.isActive == true) return
        paused = false
        playing = true
        running = "Running"
        controls?.setResults(null)
        controls?.setStatus(running)
        controls?.setRunning(true)
        updateVisibility()
        // Undispatched, so that a Stop right away still reaches the finally block.
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // The panel needs a moment to get out of the way of the first touch.
                if (editing) delay(HIDE_MS)
                setStatus(work())
            } finally {
                playing = false
                raiding = false
                controls?.setRunning(false)
                updateVisibility()
            }
        }
    }

    private fun togglePause() {
        if (job?.isActive != true) return
        paused = !paused
        controls?.setStatus(if (paused) "Paused" else running)
    }

    private fun stop() {
        if (job?.isActive != true) return
        job?.cancel()
        setStatus("Stopped")
    }

    private fun setStatus(text: String) {
        controls?.setStatus(text)
        panel?.message = text
    }

    private fun snap() = withPicture {
        store.addShot(it)
        controls?.setStatus("Screenshot saved")
    }

    /** Reads every marked item from the game as it looks right now. */
    private fun test() = withPicture { shot ->
        val lines = Mark.entries.filter { it.kind != Kind.POSITION && store.area(it) != null }
            .map { "${it.label}: ${reader.describe(it, shot)}" }
            .ifEmpty { listOf("Nothing marked yet. Press Snap, then Calibrate in Melcro.") }
        controls?.setResults(lines.joinToString("\n"))
    }

    private fun withPicture(use: suspend (Bitmap) -> Unit) {
        if (job?.isActive == true || reading?.isActive == true) return
        if (!CaptureService.running.value) {
            controls?.setStatus("Screen reading is off")
            return
        }
        reading = scope.launch {
            // The bar is part of the picture, so it has to get out of the way first.
            controls?.setHidden(true)
            val shot = try {
                delay(HIDE_MS)
                CaptureService.grab()
            } finally {
                controls?.setHidden(false)
            }
            if (shot == null) controls?.setStatus("No picture yet") else use(shot.cropToGame())
        }
    }

    private fun Bitmap.cropToGame(): Bitmap {
        val whole = screen()
        val game = gameArea()
        return crop(
            Area(
                game.left / whole.width, game.top / whole.height,
                (game.left + game.width) / whole.width, (game.top + game.height) / whole.height,
            ),
        )
    }

    private fun updateVisibility() {
        val inGame = appWindows().any { it.isRoblox() }
        val showPanel = editing && !playing
        controls?.setVisible(inGame && !showPanel)
        panel?.setVisible(inGame && showPanel)
    }

    private fun isReady(): Boolean {
        if (paused) return false
        val inFront = gameIsInFront()
        controls?.setStatus(if (inFront) running else "Waiting for Roblox")
        return inFront && controls?.touched == false
    }

    private fun gameIsInFront(): Boolean {
        // Right after a rotation Android still reports the window's old size for a moment, so check that as well.
        return screen().isLandscape() && gameArea().isLandscape() && appWindows().any { it.isFocused && it.isRoblox() }
    }

    private fun Screen.isLandscape() = width > height

    private fun appWindows() = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }

    private fun AccessibilityWindowInfo.isRoblox() = root?.packageName == ROBLOX

    private fun screen() = displaySize()

    private fun gameArea(): Screen {
        val game = appWindows().firstOrNull { it.isRoblox() } ?: return screen()
        val bounds = Rect().also(game::getBoundsInScreen)
        if (bounds.isEmpty) return screen()
        return Screen(
            bounds.width().toFloat(), bounds.height().toFloat(), bounds.left.toFloat(), bounds.top.toFloat(),
        ).below(statusBar(bounds))
    }

    /** How much of the game the status bar takes. Roblox stops hiding it when you come back from another app. */
    private fun statusBar(game: Rect): Float {
        val bars = windows.filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
            .map { Rect().also(it::getBoundsInScreen) }
            // An open notification shade is much taller.
            .filter { it.top <= 0 && it.width() >= game.width() && it.height() < game.height() / 8 }
        return max(0, (bars.maxOfOrNull { it.bottom } ?: 0) - game.top).toFloat()
    }

    companion object {
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()
        private const val HIDE_MS = 300L
        private const val RECHECK_MS = 1_000L
    }
}

/** The whole display, in its current rotation. */
@Suppress("DEPRECATION") // The replacement needs Android 11, and BlueStacks is Android 9.
fun Context.displaySize(): Screen {
    val size = Point()
    getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size)
    return Screen(size.x.toFloat(), size.y.toFloat())
}

/** What [raid] still needs to be set up, in words for the user. */
fun setupProblems(raid: Raid?, raids: RaidStore, store: Store) = buildList {
    if (raid == null) {
        add("Add a raid first: press Paths.")
    } else if ((1..raid.sections).all { raids.path(raid, it).isEmpty() }) {
        add("${raid.name} has no paths yet: press Paths on the floating bar.")
    }
    val unmarked = LiveGame.NEEDED.filter { store.area(it) == null }
    if (unmarked.isNotEmpty()) add("Mark these in Calibrate: ${unmarked.joinToString { it.label }}.")
    if (Mark.AUTO_ATTACK !in unmarked && listOf(Toggle.ON, Toggle.OFF).any { store.reference(it) == null }) {
        add("In Calibrate, save an ON and an OFF picture of the auto attack button.")
    }
}
