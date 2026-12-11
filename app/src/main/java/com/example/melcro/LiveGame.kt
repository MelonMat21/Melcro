package com.example.melcro

import android.graphics.Bitmap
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
) : Game {
    /** How far right of the screen's up the way forward in the arena is. */
    private var turn = 0f

    override fun now() = SystemClock.uptimeMillis()

    override suspend fun sleep(ms: Long) = delay(ms)

    override suspend fun awaitReady() {
        while (!isReady()) delay(250)
    }

    override suspend fun autoAttack() = grab()?.part(Mark.AUTO_ATTACK)?.let(reader::toggle) ?: Toggle.UNKNOWN

    override suspend fun counters(): Counters {
        val shot = grab()
        return Counters(
            shot?.part(Mark.SECTION)?.let { reader.counter(it) }, shot?.part(Mark.ENEMIES)?.let { reader.counter(it) },
        )
    }

    override suspend fun offer(): Offer {
        val shot = grab()
        suspend fun read(mark: Mark) = shot?.part(mark)?.let { reader.text(it) }.orEmpty()
        return Offer(
            read(Mark.CARD_1), read(Mark.CARD_2), matchName(read(Mark.NEXT_STAGE), listOf("Next Stage")) != null,
        )
    }

    override suspend fun won(): Boolean? {
        val words = grab()?.let { reader.words(it) } ?: return null
        stopIfDisconnected(words)
        val won = raidWon(words)
        // Opens the results, so that the next look can read them. Otherwise that takes the game two minutes.
        if (won == null) resultsButton(words)?.let { play(Step.Tap(it)) }
        return won
    }

    override suspend fun retry() {
        // Without raid wins the game may refuse, and it refills them every hour.
        repeat(REFILL_TRIES) {
            if (startedAgain()) return
            delay(REFILL_MS)
        }
        throw Stuck("The raid could not be started again. Are there any raid wins left?")
    }

    private suspend fun startedAgain(): Boolean {
        var asked = false
        repeat(RETRY_LOOKS) {
            delay(RETRY_MS)
            awaitReady()
            val words = grab()?.let { reader.words(it) } ?: return@repeat
            stopIfDisconnected(words)
            val button = retryButton(words)
            if (button == null) {
                if (asked) return true
            } else {
                asked = asksToRetry(words)
                play(Step.Tap(button))
                // The results stay on the screen for a moment after the answer.
                if (asked) delay(RETRY_STARTS_MS)
            }
        }
        return false
    }

    private fun stopIfDisconnected(words: List<List<Word>>) {
        if (words.flatten().any { it.text == "Disconnected" }) throw Stuck("Roblox was disconnected")
    }

    override suspend fun tap(mark: Mark) = play(Step.Tap(store.area(mark)!!.centre))

    override suspend fun play(step: Step) {
        if (!runner.run(listOf(step), turn)) throw Stuck("Touch was blocked")
    }

    override fun newArena() {
        turn = 0f
    }

    override suspend fun hitting() = grab()?.part(Mark.DPS)?.let { hitting(reader.text(it)) }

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
