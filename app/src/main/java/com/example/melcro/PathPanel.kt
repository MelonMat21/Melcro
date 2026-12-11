package com.example.melcro

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * The path editor, shown on top of the game. It can't live in the app, because Roblox leaves the game soon after
 * another app is opened. It never takes the focus, so Roblox doesn't notice it.
 */
class PathPanel(
    private val context: Context,
    private val store: RaidStore,
    private val gameArea: () -> Screen,
    play: (List<Step>) -> Unit,
    close: () -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val owner = OverlayOwner()

    /** Shown at the top, for how the last run ended. */
    var message by mutableStateOf("")

    // Raids can change in the app while the panel is closed.
    private var openings by mutableIntStateOf(0)
    private var picker: View? = null
    private var visible = false

    private val view = ComposeView(context).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        visibility = View.GONE
        setContent { PathEditor(store, openings, message, play, ::pick, close) }
    }

    init {
        val width = (WIDTH_DP * context.resources.displayMetrics.density).toInt()
        windowManager.addView(view, window(width).apply { gravity = Gravity.END })
    }

    fun opened() {
        message = ""
        openings++
    }

    fun setVisible(show: Boolean) {
        visible = show
        if (!show) endPick()
        update()
    }

    fun remove() {
        endPick()
        windowManager.removeView(view)
        owner.destroy()
    }

    private fun update() {
        view.visibility = if (visible && picker == null) View.VISIBLE else View.GONE
    }

    /** Covers the game with a see-through sheet and reports where the finger went down and up. */
    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun pick(hint: String, done: (Spot, Spot) -> Unit) {
        if (picker != null) return
        var from: Spot? = null
        val sheet = LinearLayout(context).apply {
            setBackgroundColor(0x66000000)
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            addView(TextView(context).apply {
                text = hint
                textSize = 18f
                setTextColor(Color.WHITE)
                setPadding(24, 24, 24, 24)
            })
            addView(Button(context).apply {
                text = "Cancel"
                setOnClickListener { endPick() }
            })
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> from = spot(event)
                    MotionEvent.ACTION_UP -> from?.let {
                        val to = spot(event)
                        endPick()
                        done(it, to)
                    }
                }
                true
            }
        }
        picker = sheet
        windowManager.addView(sheet, window(WindowManager.LayoutParams.MATCH_PARENT))
        update()
    }

    private fun endPick() {
        windowManager.removeView(picker ?: return)
        picker = null
        update()
    }

    private fun spot(event: MotionEvent): Spot {
        val game = gameArea()
        return Spot(
            ((event.rawX - game.left) / game.width).coerceIn(0f, 1f),
            ((event.rawY - game.top) / game.height).coerceIn(0f, 1f),
        )
    }

    private fun window(width: Int) = WindowManager.LayoutParams(
        width,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    )

    /** Compose expects an activity to provide these. */
    private class OverlayOwner : SavedStateRegistryOwner {
        override val lifecycle = LifecycleRegistry(this)
        private val controller = SavedStateRegistryController.create(this)
        override val savedStateRegistry get() = controller.savedStateRegistry

        init {
            controller.performRestore(null)
            lifecycle.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        const val WIDTH_DP = 360
    }
}
