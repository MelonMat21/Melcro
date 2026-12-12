package com.example.melcro

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/** Saved boxes, screenshots and reference pictures. All of it stays in the app's private storage. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("calibration", Context.MODE_PRIVATE)
    private val options = context.getSharedPreferences("options", Context.MODE_PRIVATE)
    private val shotDir = File(context.filesDir, "shots")
    private val referenceDir = File(context.filesDir, "references")

    /** True until anything has been marked. */
    val isNew get() = prefs.all.isEmpty()

    /** Switch to Team 2 (a Generous team) for the chest, and back to Team 1 for the fight. */
    /** Saved, so that a run stopped between the two switches still puts Team 1 back on when it starts again. */
    var onGenerousTeam: Boolean
        get() = options.getBoolean("onGenerousTeam", false)
        set(on) = options.edit { putBoolean("onGenerousTeam", on) }

    var generousTeam: Boolean
        get() = options.getBoolean("generousTeam", false)
        set(on) = options.edit { putBoolean("generousTeam", on) }

    fun area(mark: Mark): Area? = prefs.getString(mark.name, null)?.let(Area::load) ?: mark.default

    /** Null goes back to the default, if there is one. */
    fun setArea(mark: Mark, area: Area?) {
        prefs.edit { putString(mark.name, area?.save()) }
        // The old pictures show a different box, so comparing against them would give wrong answers.
        if (mark.kind == Kind.TOGGLE) referenceDir.deleteRecursively()
    }

    /** Newest first. */
    fun shots(): List<File> = shotDir.listFiles().orEmpty().sortedByDescending { it.name }

    suspend fun addShot(shot: Bitmap) {
        save(shot, File(shotDir, "${System.currentTimeMillis()}.png"))
        shots().drop(MAX_SHOTS).forEach { it.delete() }
    }

    fun reference(state: Toggle): Bitmap? = load(referenceFile(state))

    suspend fun setReference(state: Toggle, picture: Bitmap) = save(picture, referenceFile(state))

    fun setReference(state: Toggle, picture: InputStream) {
        referenceDir.mkdirs()
        referenceFile(state).outputStream().use { picture.copyTo(it) }
    }

    private fun referenceFile(state: Toggle) = File(referenceDir, "$state.png")

    private suspend fun save(bitmap: Bitmap, file: File) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        private const val MAX_SHOTS = 20

        fun load(file: File): Bitmap? = if (file.exists()) BitmapFactory.decodeFile(file.path) else null
    }
}
