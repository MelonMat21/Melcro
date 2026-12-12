package com.example.melcro

import android.graphics.Bitmap
import androidx.core.graphics.scale
import android.os.SystemClock
import kotlinx.coroutines.delay

/** The real game: reads it through [grab] and touches it through [runner]. */
class LiveGame(
    private val store: Store,
    private val reader: ScreenReader,
    private val runner: MacroRunner,
    private val grab: () -> Bitmap?,
    private val isReady: () -> Boolean,
    private val back: () -> Unit,
    private val log: (String) -> Unit = {},
) : Game {
    /** How far right of the screen's up the way forward in the arena is. */
    private var turn = 0f

    /** The words above the champions, so that they're never taken for enemies. */
    private var team = emptySet<String>()

    // The full wait is kept when the countdown is never seen, so that walking never starts before the raid does.
    override suspend fun countdown(ms: Long) {
        val end = now() + ms
        var seen = false
        var gone = 0
        while (now() < end) {
            val counting = grab()?.let { shot -> reader.words(shot.crop(COUNTDOWN)).flatten().any { it.text.startsWith("Starting", ignoreCase = true) } }
            if (counting == true) {
                seen = true
                gone = 0
            }
            // One look without the words can be a misreading, so it takes two in a row.
            if (seen && counting == false && ++gone == 2) return delay(AFTER_COUNTDOWN_MS)
            delay(LOOK_MS)
        }
    }

    override suspend fun learnTeam() {
        // A run stopped between the two switches leaves the Generous team on, so the next run starts by picking Team 1.
        if (onTeam2 && !team1Checked) {
            team1Checked = true
            val words = grab()?.let { reader.words(it) }
            if (words != null && pickTeam(words, TEAM_1)) {
                onTeam2 = false
                log("Team 1 on")
            } else {
                log("Team 1: could not switch, check the team")
            }
        }
        team = sceneWords().map { it.text }.toSet()
    }

    override suspend fun chase(): Target? {
        val shot = grab() ?: return null
        val words = sceneWords(shot)
        // Walking would do nothing useful while cards are being offered.
        if (words.any { it.text.equals("Choose", ignoreCase = true) }) return null
        val target = enemyAngle(words, team, shot.width.toFloat() / shot.height) ?: return null
        awaitReady()
        // With Shift, because a recording without it only walks half as far.
        val walk = listOf(Press(PcKey.UP, 0, CHASE_MS), Press(PcKey.SPRINT, 0, CHASE_MS))
        if (!runner.run(listOf(Step.Keys(walk, CHASE_MS)), target.angle)) throw Stuck("Touch was blocked")
        return target
    }

    /** The words in the middle of the game, enlarged because names far away are small. */
    private suspend fun sceneWords(shot: Bitmap? = grab()): List<Word> {
        val part = shot?.crop(SCENE) ?: return emptyList()
        return reader.words(part.scale(part.width * 2, part.height * 2)).flatten()
            .map { Word(it.text, Spot(SCENE.left + it.at.x * SCENE.width, SCENE.top + it.at.y * SCENE.height)) }
    }

    /** True while Team 2 is equipped for the chest. */
    private var onTeam2: Boolean
        get() = store.onGenerousTeam
        set(on) { store.onGenerousTeam = on }

    /** True once this raid's switch to Team 2 is over, whether it worked or not, so it's done only once. */
    private var team1Checked = false
    private var team2Tried = false

    /** Looks at the win so far without the Champions button, which can be hidden for a moment. */
    private var team2Looks = 0

    override fun now() = SystemClock.uptimeMillis()

    override suspend fun sleep(ms: Long) = delay(ms)

    override suspend fun awaitReady() {
        while (!isReady()) delay(250)
    }

    /** Where the Auto attack button is. It moves with the number of champions, so it's found by its label. */
    private var autoArea: Area? = null

    override suspend fun autoAttack(): Toggle {
        val shot = grab() ?: return Toggle.UNKNOWN
        val area = autoArea ?: findAuto(shot)?.also { autoArea = it } ?: store.area(Mark.AUTO_ATTACK)
        return area?.let { reader.toggle(shot.crop(it)) } ?: Toggle.UNKNOWN

    }

    /** Where along the bottom the button looks like its ON or OFF picture. It keeps the size it was marked with. */
    private fun findAuto(shot: Bitmap): Area? {
        val marked = store.area(Mark.AUTO_ATTACK) ?: return null
        val stripWidth = HOTBAR.right - HOTBAR.left
        val stripHeight = HOTBAR.bottom - HOTBAR.top
        val (x, y) = reader.findToggle(
            shot.crop(HOTBAR), shot.width * marked.width, shot.height * (marked.bottom - marked.top),
        ) ?: return null
        val left = HOTBAR.left + x * stripWidth
        val top = HOTBAR.top + y * stripHeight
        return Area(left, top, left + marked.width, top + marked.bottom - marked.top)
    }

    override suspend fun counters(): Counters {
        val shot = grab()
        return Counters(
            shot?.part(Mark.SECTION)?.let { reader.counter(it) }, shot?.part(Mark.ENEMIES)?.let { reader.counter(it) },
        )
    }

    override suspend fun offer(): Offer {
        val shot = grab()
        suspend fun read(mark: Mark) = shot?.part(mark)?.let { reader.text(it) }.orEmpty()
        val inBox = matchName(read(Mark.NEXT_STAGE), NEXT_STAGE) != null
        // The marked box first, because it's quick; otherwise the button can be anywhere in the middle of the screen.
        nextStageAt = if (inBox) null else shot?.let { findNextStage(it) }
        return Offer(read(Mark.CARD_1), read(Mark.CARD_2), inBox || nextStageAt != null)
    }

    /** Where Next Stage or Fight Boss was last seen outside its marked box. */
    private var nextStageAt: Spot? = null

    private suspend fun findNextStage(shot: Bitmap): Spot? {
        val line = reader.words(shot.crop(MIDDLE)).firstOrNull { line ->
            matchName(line.joinToString(" ") { it.text }, NEXT_STAGE) != null
        } ?: return null
        val x = line.map { it.at.x }.average().toFloat()
        val y = line.map { it.at.y }.average().toFloat()
        return Spot(MIDDLE.left + x * MIDDLE.width, MIDDLE.top + y * (MIDDLE.bottom - MIDDLE.top))
    }

    override suspend fun won(): Boolean? {
        val words = grab()?.let { reader.words(it) } ?: return null
        stopIfDisconnected(words)
        val won = raidWon(words)
        // The rewards are set when the game opens the results by itself a few seconds after VICTORY, so the
        // Generous team goes on as soon as VICTORY shows, or as soon as the win does if that was missed. Never on a loss.
        val victory = words.flatten().any { it.text.equals("VICTORY", ignoreCase = true) }
        if (store.generousTeam && !team2Tried && (won == true || (won == null && victory))) {
            if (words.flatten().none { it.text == "Champions" } && ++team2Looks < TEAM_TRIES) return null
            team2Tried = true
            val switched = pickTeam(words, TEAM_2)
            // Team 1 goes back on before Retry even when the switch looked like it failed: being sure costs a few seconds,
            // a raid on the wrong team loses.
            onTeam2 = true
            log(if (switched) "Generous team on" else "Generous team: could not switch, the reward is the normal one")
            return null
        }
        // Opens the results, so that the next look can read them. Otherwise that takes the game two minutes.
        if (won == null) resultsButton(words)?.let { play(Step.Tap(it)) }
        return won
    }

    override suspend fun retry() {
        team2Tried = false
        team2Looks = 0
        // Without raid wins the game may refuse, and it refills them every hour.
        repeat(REFILL_TRIES) {
            if (startedAgain()) {
                backToTeam1()
                return
            }
            delay(REFILL_MS)
        }
        throw Stuck("The raid could not be started again. Are there any raid wins left?")
    }

    private suspend fun startedAgain(): Boolean {
        var asked = false
        // The first look, and the one right after the team switch, go at once: the results are already up.
        var quick = true
        // A look that reads nothing also shows no button, so the button has to be missing from two looks in a row.
        var gone = 0
        repeat(RETRY_LOOKS) {
            if (!quick) delay(RETRY_MS)
            quick = false
            awaitReady()
            val words = grab()?.let { reader.words(it) } ?: return@repeat
            stopIfDisconnected(words)
            val button = retryButton(words)
            if (button == null) {
                if (asked && ++gone == 2) return true
            } else {
                gone = 0
                asked = asksToRetry(words)
                // After the chest, before the next raid: the results' own Retry button is on the screen.
                if (onTeam2 && words.flatten().any { it.text == "Retry" } && pickTeam(words, TEAM_1)) {
                    onTeam2 = false
                    log("Team 1 back on")
                    quick = true
                    return@repeat
                }
                play(Step.Tap(button))
                // The results stay on the screen for a moment after the answer: it goes on once they're gone.
                if (asked) {
                    val end = now() + RETRY_STARTS_MS
                    while (now() < end) {
                        delay(LOOK_MS * 2)
                        awaitReady()
                        val shot = grab() ?: continue
                        if (retryButton(reader.words(shot)) != null) gone = 0 else if (++gone == 2) return true
                    }
                }
            }
        }
        return false
    }

    /** If the results didn't let Team 1 back on, it goes on as soon as the next raid shows the Champions button. */
    private suspend fun backToTeam1() {
        repeat(TEAM_LOOKS) {
            if (!onTeam2) return
            delay(RETRY_MS)
            awaitReady()
            val words = grab()?.let { reader.words(it) } ?: return@repeat
            if (pickTeam(words, TEAM_1)) {
                onTeam2 = false
                log("Team 1 back on")
            }
        }
        if (onTeam2) log("Team 1: could not switch back, check the team before the next raid")
        onTeam2 = false
    }

    /** Champions, Teams, the team's row, which closes the list, then the Champions menu's X. False without Champions. */
    private suspend fun pickTeam(words: List<List<Word>>, team: Spot): Boolean {
        // The side buttons move between the lobby and a raid, so Champions is found by its label.
        val champions = words.flatten().firstOrNull { it.text == "Champions" }?.at ?: return false
        awaitReady()
        play(Step.Tap(champions))
        // Each step goes on as soon as the screen shows it worked, instead of after a fixed wait.
        // The menu's size depends on the screen, so its Teams button is found by its word along the bottom.
        // Only small parts of the screen are read, which keeps each look quick on slower phones.
        val teams = seen { shot ->
            reader.words(shot.crop(MENU_BOTTOM)).flatten().firstOrNull { it.text == "Teams" }?.at
                ?.let { Spot(MENU_BOTTOM.left + it.x * MENU_BOTTOM.width, MENU_BOTTOM.top + it.y * MENU_BOTTOM.height) }
        } ?: TEAMS
        // The list's size depends on the screen and the champions, so the row is found by its number's shape.
        // A tap while the menu is still opening is lost, so Teams is pressed again until the rows show.
        val index = if (team == TEAM_1) 0 else 1
        var row: Spot? = null
        repeat(TICK_TRIES) {
            if (row != null) return@repeat
            awaitReady()
            play(Step.Tap(teams))
            row = seen { shot -> teamRowsIn(shot).getOrNull(index) }
        }
        // A guessed row can pick the wrong team for the next fight, so without the number the team stays as it is.
        // A tap the game misses changes nothing, so the tick has to move to the row before it counts.
        // Tapping the team that is already on makes the menu jump, so an already ticked team counts as picked.
        var picked = grab()?.let { tickedIn(it) == index } == true
        if (row != null && !picked) {
            repeat(TICK_TRIES) {
                if (picked) return@repeat
                awaitReady()
                play(Step.Tap(Spot(row!!.x + ROW_TAP, row!!.y)))
                // Picking a team can close the list, which leaves no tick to see, so that counts too.
                picked = seen { shot -> true.takeIf { teamRowsIn(shot).isEmpty() || tickedIn(shot) == index } } != null
            }
        }
        // A menu left open hides the whole game, so X is pressed until the champion search is gone.
        repeat(CLOSE_TRIES) {
            awaitReady()
            play(Step.Tap(grab()?.let { redX(it) } ?: CLOSE))
            val closed = seen { shot -> true.takeIf { reader.words(shot.crop(SEARCH_BOX)).flatten().none { it.text.startsWith("Search") } } }
            if (closed != null) return picked
        }
        return picked
    }

    /** What [look] finds on the screen, looking again until it finds something or [TEAM_MS] has passed. */
    private suspend fun <T : Any> seen(look: suspend (Bitmap) -> T?): T? {
        val end = now() + TEAM_MS
        while (now() < end) {
            delay(LOOK_MS)
            grab()?.let { look(it) }?.let { return it }
        }
        return null
    }

    private fun tickedIn(shot: Bitmap): Int? {
        val rows = teamRowsIn(shot).map { (it.x * shot.width).toInt() to (it.y * shot.height).toInt() }
        val pixels = IntArray(shot.width * shot.height).also { shot.getPixels(it, 0, shot.width, 0, 0, shot.width, shot.height) }
        return tickedRow(pixels, shot.width, rows)
    }

    private fun teamRowsIn(shot: Bitmap): List<Spot> {
        val part = shot.crop(TEAM_LIST)
        val pixels = IntArray(part.width * part.height).also { part.getPixels(it, 0, part.width, 0, 0, part.width, part.height) }
        return teamRows(pixels, part.width).map { (x, y) ->
            Spot(TEAM_LIST.left + x.toFloat() / part.width * TEAM_LIST.width, y.toFloat() / part.height)
        }
    }

    /** The middle of the menu's red close button, the only clearly red thing in the top right while a menu is open. */
    private fun redX(shot: Bitmap): Spot? {
        var count = 0
        var sumX = 0L
        var sumY = 0L
        val step = (shot.width / 400).coerceAtLeast(1)
        for (y in 0 until shot.height / 4 step step) for (x in shot.width * 3 / 4 until shot.width step step) {
            val pixel = shot.getPixel(x, y)
            val red = pixel shr 16 and 0xFF
            // Also when a list in front dims it.
            if (red > 120 && red > 2 * (pixel shr 8 and 0xFF) && red > 2 * (pixel and 0xFF)) {
                count++
                sumX += x
                sumY += y
            }
        }
        if (count < MIN_RED) return null
        return Spot(sumX.toFloat() / count / shot.width, sumY.toFloat() / count / shot.height)
    }

    private fun stopIfDisconnected(words: List<List<Word>>) {
        if (words.flatten().any { it.text == "Disconnected" }) throw Stuck("Roblox was disconnected")
    }

    override suspend fun tap(mark: Mark) = play(Step.Tap(
        nextStageAt.takeIf { mark == Mark.NEXT_STAGE }
            ?: (autoArea.takeIf { mark == Mark.AUTO_ATTACK } ?: store.area(mark)!!).centre,
    ))

    override suspend fun play(step: Step) {
        if (!runner.run(listOf(step), turn)) throw Stuck("Touch was blocked")
    }

    override fun newArena(turn: Float) {
        this.turn = turn
        // Found again in every arena, in case it was read wrongly or the champions changed.
        autoArea = null
    }

    // The DPS counter also moves with the number of champions, so a wide strip is read and the number found in it.
    override suspend fun hitting() = grab()?.crop(DPS_STRIP)?.let { strip ->
        hitting(reader.text(strip))
    }

    override suspend fun respawn(turn: Float) {
        // In the game, Back opens the Roblox menu, or closes it when it's still open from a failed try.
        val pressed = (1..MENU_TRIES).any {
            awaitReady()
            back()
            press(MENUS) { !asksToRespawn(it) } && press(listOf(QUESTION)) { asksToRespawn(it) }
        }
        if (!pressed) throw Stuck("The Respawn button did not appear")
        delay(RESPAWN_MS)
        awaitReady()
        this.turn = turn
    }

    /** Presses Respawn as soon as the words in one of [areas] are the [expected] ones. False if that doesn't happen. */
    private suspend fun press(areas: List<Area>, expected: (List<List<Word>>) -> Boolean): Boolean {
        repeat(MENU_LOOKS) {
            delay(MENU_MS)
            awaitReady()
            val shot = grab()
            for (area in areas) {
                val words = shot?.let { reader.words(it.crop(area)) }.orEmpty()
                val button = respawnButton(words)
                if (button != null && expected(words)) {
                    play(Step.Tap(Spot(area.left + button.x * area.width, area.top + button.y * area.height)))
                    return true
                }
            }
        }
        return false
    }

    private fun Bitmap.part(mark: Mark) = store.area(mark)?.let { crop(it) }

    companion object {
        // shortcut: measured on a 20:9 phone (POCO M6 Pro), make them calibration marks if other screens need it.
        private val TEAMS = Spot(0.2075f, 0.931f)
        private val TEAM_1 = Spot(0.6075f, 0.324f)
        private val TEAM_2 = Spot(0.6075f, 0.458f)
        private val CLOSE = Spot(0.916f, 0.092f)
        private val MENU_BOTTOM = Area(0f, 0.75f, 0.5f, 1f)
        private val SEARCH_BOX = Area(0f, 0f, 0.5f, 0.3f)
        private val TEAM_LIST = Area(0.25f, 0f, 0.5f, 1f)
        /** From a row's number into the row, past the number. */
        private const val ROW_TAP = 0.2f
        private const val CLOSE_TRIES = 3
        private const val TEAM_TRIES = 5
        private const val TICK_TRIES = 3
        /** Where "Starting in" shows at the start of a raid. */
        private val COUNTDOWN = Area(0.3f, 0.35f, 0.7f, 0.65f)
        /** The game lets the player move a moment after the number goes. */
        private const val AFTER_COUNTDOWN_MS = 300L
        /** The game without the side buttons, the quests, Melcro's bar and the hotbar. */
        private val SCENE = Area(0.15f, 0.22f, 0.72f, 0.8f)
        /** About a quarter of the way across an arena. */
        private const val CHASE_MS = 1_200L
        private const val MIN_RED = 20
        private val NEXT_STAGE = listOf("Next Stage", "Fight Boss")
        private val MIDDLE = Area(0.2f, 0.15f, 0.8f, 0.85f)
        private val HOTBAR = Area(0.3f, 0.75f, 0.85f, 1f)
        private val DPS_STRIP = Area(0f, 0.15f, 0.4f, 0.25f)
        /** The longest each step of a team switch may take. */
        private const val TEAM_MS = 4_000L
        private const val LOOK_MS = 300L
        private const val TEAM_LOOKS = 20
        private const val RETRY_LOOKS = 30
        private const val RETRY_MS = 1_500L
        private const val RETRY_STARTS_MS = 5_000L
        private const val REFILL_TRIES = 40
        private const val REFILL_MS = 60_000L
        private const val MENU_TRIES = 4
        private const val MENU_LOOKS = 4

        // Only the parts of the Roblox menu that matter, because reading the whole screen can take many seconds.
        // Phones show Respawn at the top of the menu and BlueStacks at the bottom.
        private val MENU_TOP = Area(0.05f, 0.3f, 0.95f, 0.47f)
        private val MENUS = listOf(Area(0.05f, 0.75f, 0.95f, 1f), MENU_TOP)
        private val QUESTION = Area(0.1f, 0.3f, 0.9f, 0.72f)
        private const val MENU_MS = 800L
        private const val RESPAWN_MS = 8_000L

        val NEEDED = listOf(
            Mark.AUTO_ATTACK, Mark.SECTION, Mark.CARD_1, Mark.CARD_2, Mark.NEXT_STAGE, Mark.DPS,
        )

        /** Everything Melcro's own bar must not cover. */
        fun keepClear(area: (Mark) -> Area?) = (NEEDED + Mark.ENEMIES).mapNotNull(area) + MENU_TOP
    }
}
