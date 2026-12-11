package com.example.melcro

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real text recognizer on counters drawn like the game's: small, white and outlined. */
@RunWith(AndroidJUnit4::class)
class ScreenReaderTest {
    private val reader = ScreenReader(Store(InstrumentationRegistry.getInstrumentation().targetContext))

    @Test
    fun readsSmallCounters() = runBlocking {
        val expected = (0..12).map { "$it" } + listOf("1/2", "3/4", "252")
        for (font in listOf("sans-serif", "sans-serif-black", "sans-serif-condensed")) {
            assertEquals(font, expected, expected.map { reader.counter(draw(it, font))?.toString() })
        }
    }

    @Test
    fun emptyBoxIsNotANumber() = runBlocking { assertEquals(null, reader.counter(draw("", "sans-serif"))) }

    private fun draw(text: String, font: String): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 26f
            typeface = Typeface.create(font, Typeface.BOLD)
        }
        val picture = createBitmap(paint.measureText(text).toInt() + 12, 32)
        val canvas = Canvas(picture)
        canvas.drawColor(Color.rgb(20, 70, 90))
        for ((style, color) in listOf(Paint.Style.STROKE to Color.BLACK, Paint.Style.FILL to Color.WHITE)) {
            paint.style = style
            paint.color = color
            paint.strokeWidth = 4f
            canvas.drawText(text, 6f, 25f, paint)
        }
        return picture
    }
}
