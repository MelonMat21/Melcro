package com.example.melcro

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.blue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.green
import androidx.core.graphics.red
import androidx.core.graphics.scale
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.ceil

/** Reads the marked boxes out of a picture of the game, on the phone itself. */
class ScreenReader(private val store: Store) {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** What the macro sees for [mark], in words for the Test buttons. */
    suspend fun describe(mark: Mark, shot: Bitmap): String {
        val area = store.area(mark) ?: return "not marked yet"
        val picture = shot.crop(area)
        return when (mark.kind) {
            Kind.POSITION -> "add a Walk step in Paths to try it"
            Kind.TOGGLE -> toggle(picture)?.name ?: "save an ON and an OFF picture first"
            Kind.NUMBER -> counter(picture)?.toString() ?: "no clear number"
            Kind.TEXT -> text(picture).let { if (it.isEmpty()) "no text" else "\"$it\"" }
        }
    }

    suspend fun counter(picture: Bitmap): Counter? = agree(text(picture), text(picture.anchored()))

    /** The white parts of the picture in black on white, with [ANCHOR] written in front. */
    private fun Bitmap.anchored(): Bitmap {
        val digits = scale(width * ANCHOR_HEIGHT / height, ANCHOR_HEIGHT).copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(digits.width * digits.height)
        digits.getPixels(pixels, 0, digits.width, 0, 0, digits.width, digits.height)
        for (i in pixels.indices) {
            val white = minOf(pixels[i].red, pixels[i].green, pixels[i].blue) > WHITE
            pixels[i] = if (white) Color.BLACK else Color.WHITE
        }
        digits.setPixels(pixels, 0, digits.width, 0, 0, digits.width, digits.height)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = ANCHOR_HEIGHT * 0.95f
            typeface = Typeface.DEFAULT_BOLD
        }
        val margin = ANCHOR_HEIGHT / 2
        val start = margin + paint.measureText(ANCHOR)
        return createBitmap(start.toInt() + digits.width + margin, ANCHOR_HEIGHT + 2 * margin).also {
            val canvas = Canvas(it)
            canvas.drawColor(Color.WHITE)
            canvas.drawText(ANCHOR, margin.toFloat(), margin + ANCHOR_HEIGHT * 0.83f, paint)
            canvas.drawBitmap(digits, start, margin.toFloat(), null)
        }
    }

    /** Null without both reference pictures. */
    fun toggle(picture: Bitmap): Toggle? {
        val on = store.reference(Toggle.ON) ?: return null
        val off = store.reference(Toggle.OFF) ?: return null
        return classify(picture.sample(), on.sample(), off.sample())
    }

    /** Where in [picture] the toggle is, as the fraction of its width and height of the top left corner. */
    fun findToggle(picture: Bitmap, toggleWidth: Float, toggleHeight: Float): Pair<Float, Float>? {
        val on = store.reference(Toggle.ON) ?: return null
        val off = store.reference(Toggle.OFF) ?: return null
        // Shrunk so that the toggle is SAMPLE pixels wide, like the samples it's compared with.
        val width = (picture.width * SAMPLE / toggleWidth).toInt()
        val height = (picture.height * SAMPLE / toggleHeight).toInt()
        val pixels = IntArray(width * height)
        picture.scale(width, height).getPixels(pixels, 0, width, 0, 0, width, height)
        val (left, top) = findToggle(pixels, width, on.sample(), off.sample(), SAMPLE) ?: return null
        return left.toFloat() / width to top.toFloat() / height
    }

    /** Every line of words in [picture], and where in the picture each word is. */
    suspend fun words(picture: Bitmap): List<List<Word>> = suspendCancellableCoroutine { done ->
        recognizer.process(InputImage.fromBitmap(picture, 0))
            .addOnSuccessListener { text ->
                done.resume(text.textBlocks.flatMap { it.lines }.map { line ->
                    line.elements.mapNotNull { word ->
                        val box = word.boundingBox ?: return@mapNotNull null
                        Word(word.text, Spot(box.exactCenterX() / picture.width, box.exactCenterY() / picture.height))
                    }
                })
            }
            .addOnFailureListener { done.resume(emptyList()) }
    }

    suspend fun text(picture: Bitmap): String {
        // Game counters are tiny, and the recognizer needs letters of a decent size.
        val factor = ceil(TEXT_HEIGHT / picture.height).coerceAtLeast(1f)
        val large = picture.scale((picture.width * factor).toInt(), (picture.height * factor).toInt())
        return suspendCancellableCoroutine { done ->
            recognizer.process(InputImage.fromBitmap(large, 0))
                .addOnSuccessListener { done.resume(it.text.replace('\n', ' ').trim()) }
                .addOnFailureListener { done.resume("") }
        }
    }

    private fun Bitmap.sample(): IntArray {
        val pixels = IntArray(SAMPLE * SAMPLE)
        scale(SAMPLE, SAMPLE).getPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
        return pixels
    }

    private companion object {
        const val TEXT_HEIGHT = 96f
        const val ANCHOR_HEIGHT = 64
        const val WHITE = 170
        const val SAMPLE = 24
    }
}

fun Bitmap.crop(area: Area): Bitmap {
    val x = (area.left * width).toInt().coerceIn(0, width - 1)
    val y = (area.top * height).toInt().coerceIn(0, height - 1)
    return Bitmap.createBitmap(
        this, x, y,
        (area.width * width).toInt().coerceIn(1, width - x),
        (area.height * height).toInt().coerceIn(1, height - y),
    )
}
