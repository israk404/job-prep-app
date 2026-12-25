package com.israk.jobprep.core

import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Short lines about what the app did while nobody was looking, without questions and without keys. Settings can copy them when something does not work. */
class Diary(private val file: File, private val now: () -> LocalDateTime = { LocalDateTime.now() }) {
    @Synchronized fun add(text: String) {
        try {
            if (file.length() > FULL) file.writeText(file.readText().takeLast(FULL / 2).substringAfter('\n'))
            file.appendText(now().format(STAMP) + "  " + clean(text.replace('\n', ' ').take(400)) + "\n")
        } catch (e: IOException) { }
    }

    @Synchronized fun last(lines: Int): String = try { file.readLines().takeLast(lines).joinToString("\n") } catch (e: IOException) { "" }

    companion object {
        private const val FULL = 40_000
        private val STAMP = DateTimeFormatter.ofPattern("d MMM HH:mm:ss", Locale.ENGLISH)
        private val SECRET = Regex("(?=[A-Za-z_-]*\\d)[A-Za-z0-9_-]{20,}")
        /** Anything that looks like a key is taken out. */
        fun clean(text: String): String = text.replace(SECRET, "(hidden)")
    }
}
