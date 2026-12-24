package com.israk.jobprep.core

import java.text.Normalizer

/** Text helpers that treat different spellings of the same Bangla character as equal. */
object BanglaText {
    private const val HASANTA = '\u09CD'

    /** Same characters in one fixed order, with invisible joiners removed. */
    fun tidy(s: String): String =
        Normalizer.normalize(Normalizer.normalize(s, Normalizer.Form.NFC), Normalizer.Form.NFD)
            .replace("\u200C", "").replace("\u200D", "")

    /** Bangla digits become 0-9. */
    fun asciiDigits(s: String): String = buildString(s.length) {
        for (c in s) append(if (c in '০'..'৯') '0' + (c - '০') else c)
    }

    /** Only letters and digits, for comparing two texts. */
    fun key(s: String): String = buildString(s.length) {
        for (c in asciiDigits(tidy(s)).lowercase())
            if (c in '\u0980'..'\u09FF' || c in 'a'..'z' || c in '0'..'9') append(c)
    }

    fun letterCount(s: String): Int = key(s).length

    /** Bangla words of two or more characters. */
    fun words(s: String): List<String> =
        Regex("[\u0980-\u09FF]+").findAll(tidy(s)).map { it.value }
            .filter { it.length > 1 && !it.all { c -> c in '০'..'৯' } }.toList()

    fun numbers(s: String): List<String> =
        Regex("\\d+(?:\\.\\d+)?").findAll(asciiDigits(s)).map { it.value }.toList()

    fun hasNegation(s: String): Boolean {
        val w = words(s)
        return w.any { it == tidy("নয়") || it == tidy("নয়।") || it == "নেই" || it == "নাই" || it == "না" || it == "অশুদ্ধ" || it == "ভুল" } ||
            Regex("\\b(not|except|incorrect|never|no)\\b", RegexOption.IGNORE_CASE).containsMatchIn(s)
    }

    fun grams(s: String, n: Int): Set<Int> {
        val k = key(s)
        if (k.length < n) return if (k.isEmpty()) emptySet() else setOf(k.hashCode())
        return (0..k.length - n).mapTo(HashSet()) { k.substring(it, it + n).hashCode() }
    }

    private fun isVowelSign(c: Char) = c in '\u09BE'..'\u09C4' || c == '\u09C7' || c == '\u09C8' || c == '\u09CB' || c == '\u09CC'

    /**
     * Share of Bangla words that cannot exist: starting with a vowel sign, or with two in a row.
     * Some PDFs look fine but hold scrambled text; those must be read as pictures.
     */
    fun brokenShare(s: String): Double {
        val all = Regex("[\u0980-\u09FF]+").findAll(Normalizer.normalize(s, Normalizer.Form.NFC)).map { it.value }.toList()
        if (all.isEmpty()) return 0.0
        val bad = all.count { w -> isVowelSign(w[0]) || w[0] == HASANTA || w.zipWithNext().any { (a, b) -> isVowelSign(a) && isVowelSign(b) } }
        return bad.toDouble() / all.size
    }

    /** True when the text layer of a PDF page can be used instead of a picture. */
    fun usablePdfText(s: String): Boolean = letterCount(s) >= 15 && brokenShare(s) < 0.04
}
