package com.example.melcro

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** The floating bar, with test results underneath. Drag it by its status text. */
@SuppressLint("SetTextI18n", "ClickableViewAccessibility")
class Controls(
    context: Context,
    private val screen: () -> Screen,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onSnap: () -> Unit,
    onTest: () -> Unit,
    onPaths: () -> Unit,
) {
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val status = TextView(context).apply {
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        width = dp(130)
        minHeight = dp(48)
        // A taller bar would cover more of the game; the log keeps the whole line.
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(12), 0, dp(12), 0)
    }

    private val results = TextView(context).apply {
        setTextColor(Color.WHITE)
        setPadding(dp(12), 0, dp(12), dp(12))
        visibility = View.GONE
        setOnClickListener { setResults(null) }
    }
    private val buttons = LinearLayout(context).apply {
        addView(status)
        val actions = listOf(
            "Start" to onStart, "Pause" to onPause, "Stop" to onStop, "Snap" to onSnap, "Test" to onTest,
            "Paths" to onPaths,
        )
        for ((label, action) in actions) {
            addView(Button(context).apply {
                text = label
                tag = label
                minimumWidth = dp(72)
                minWidth = dp(72)
                setOnClickListener { action() }
            })
        }
    }
    private var wanted = false
    private var hidden = false

    /** True while a finger is on the bar. The macro waits, because its own touches would break the press. */
    var touched = false
        private set

    private val bar = object : LinearLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            touched = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
            return super.dispatchTouchEvent(event)
        }
    }.apply {
        background = GradientDrawable().apply {
            setColor(0xE6202028.toInt())
            cornerRadius = dp(12).toFloat()
        }
        visibility = View.GONE
        orientation = LinearLayout.VERTICAL
        addView(buttons)
        addView(results)
    }
    private val position = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // Without LAYOUT_IN_SCREEN a status bar pushes this bar down, onto the counters.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }

    init {
        var startX = 0f
        var startY = 0f
        status.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = position.x - event.rawX
                    startY = position.y - event.rawY
                }
                MotionEvent.ACTION_MOVE -> moveTo(startX + event.rawX, startY + event.rawY)
            }
            true
        }
        fitWidth()
        windowManager.addView(bar, position)
    }

    // Android squeezes wrap_content windows to dialog width, which crushed the last button.
    private fun fitWidth() {
        bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        position.width = bar.measuredWidth
    }

    /** Leaves only what is useful during a run, so the bar covers less of the game. */
    fun setRunning(running: Boolean) {
        // Locking the phone makes Android end screen reading.
        bar.keepScreenOn = running
        for (label in listOf("Start", "Snap", "Test", "Paths")) {
            buttons.findViewWithTag<View>(label).visibility = if (running) View.GONE else View.VISIBLE
        }
        fitWidth()
        moveTo(position.x.toFloat(), position.y.toFloat())
    }

    /** Moves the bar off [avoid], in pixels on the display. False when there is no room. */
    fun keepClearOf(avoid: List<Area>): Boolean {
        val size = screen()
        val at = IntArray(2).also(bar::getLocationOnScreen)
        val free = freeSpot(
            bar.width.toFloat(), bar.height.toFloat(), Spot(at[0].toFloat(), at[1].toFloat()), size, avoid,
        ) ?: return false
        moveTo(position.x + free.x - at[0], position.y + free.y - at[1])
        return true
    }

    fun setStatus(text: String) {
        if (status.text.toString() != text) status.text = text
    }

    /** Shown under the buttons until tapped. Null removes them. */
    fun setResults(text: String?) {
        results.text = text
        results.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    fun setVisible(visible: Boolean) {
        wanted = visible
        update()
    }

    /** Takes the bar off the screen for a moment, whatever [setVisible] says. */
    fun setHidden(hide: Boolean) {
        hidden = hide
        update()
    }

    private fun update() {
        val visible = wanted && !hidden
        bar.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) touched = false
    }

    fun remove() = windowManager.removeView(bar)

    /** Stays in the top part of the screen, so the macro's own touches never land on the bar. */
    private fun moveTo(x: Float, y: Float) {
        val size = screen()
        val sideways = ((size.width - position.width) / 2).coerceAtLeast(0f)
        position.x = x.coerceIn(-sideways, sideways).toInt()
        position.y = y.coerceIn(0f, size.height * BAR_DEPTH).toInt()
        windowManager.updateViewLayout(bar, position)
    }

    private fun dp(value: Int) = (value * density).toInt()
}
