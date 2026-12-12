package com.example.melcro

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** What the macro did and when, kept on this device. */
class RunLog(context: Context) {
    private val file = File(context.filesDir, "log.txt")

    fun add(line: String) {
        if (file.length() > MAX_BYTES) file.writeText(file.readText().takeLast(MAX_BYTES / 2).substringAfter('\n'))
        file.appendText("${LocalDateTime.now().format(TIME)}  $line\n")
    }

    /** Newest first. */
    fun latest(): List<String> = if (file.exists()) file.readLines().takeLast(300).reversed() else emptyList()

    private companion object {
        const val MAX_BYTES = 1_000_000
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
    }
}
