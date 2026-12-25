package com.israk.jobprep.core

enum class PageMatch { NEW, MAYBE, SAME }

enum class QuestionMatch { DIFFERENT, RELATED, SAME }

/** Finds pages and questions that are already stored, before any AI is used. */
object Repeats {
    const val SAME_PAGE = 0.30
    const val MAYBE_PAGE = 0.13

    /** Sorted numbers instead of a set: thousands of pages are kept in memory this way. */
    fun fingerprint(pageText: String): IntArray = BanglaText.grams(pageText, 4).toIntArray().also { it.sort() }

    private fun shared(a: IntArray, b: IntArray): Int {
        var i = 0; var j = 0; var n = 0
        while (i < a.size && j < b.size) when { a[i] == b[j] -> { n++; i++; j++ }; a[i] < b[j] -> i++; else -> j++ }
        return n
    }

    fun similarity(a: Set<Int>, b: Set<Int>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val (small, big) = if (a.size <= b.size) a to b else b to a
        return small.count { it in big }.toDouble() / small.size
    }

    /** Pages with little text look alike by chance, so for them nearly everything has to agree. */
    fun pageScore(a: IntArray, b: IntArray): Double {
        val small = minOf(a.size, b.size)
        if (small < 40) return 0.0
        val s = shared(a, b).toDouble() / small
        return if (small >= 300 || (s >= 0.6 && maxOf(a.size, b.size) <= 2 * small)) s else 0.0
    }

    /** Fingerprint of a question with its options, for finding it on a page. Null when it is too short to tell. */
    fun questionPrint(text: String, options: List<String>): IntArray? =
        BanglaText.grams(text + " " + options.joinToString(" "), 4).takeIf { it.size >= 12 }?.toIntArray()

    /** True when a stored question can be recognised in the rough offline reading of a page. */
    fun isOnPage(question: IntArray, page: IntArray): Boolean = question.count { page.binarySearch(it) >= 0 } >= 0.5 * question.size

    /** Weighs both signs: the page as a whole, and how many of its questions are stored already. */
    fun judge(pageScore: Double, known: Int, about: Int): PageMatch {
        val share = known.toDouble() / maxOf(known, about, 1)
        return when {
            pageScore >= SAME_PAGE || (known >= 3 && share >= 0.6) || (about <= 3 && known >= 1 && share > 0.9) -> PageMatch.SAME
            (known >= 2 && share >= 0.25) || (known >= 1 && pageScore >= MAYBE_PAGE) -> PageMatch.MAYBE
            else -> PageMatch.NEW
        }
    }

    /** Written questions have no options to compare, and the parts of one question share their beginning. So nearly all of it has to agree, and its end as well. */
    fun sameWritten(q1: String, q2: String): QuestionMatch {
        val a = BanglaText.grams(q1, 3); val b = BanglaText.grams(q2, 3)
        if (a.isEmpty() || b.isEmpty()) return QuestionMatch.DIFFERENT
        val both = a.count { it in b }; val alike = both.toDouble() / (a.size + b.size - both)
        val same = alike >= 0.85 && BanglaText.numbers(q1).sorted() == BanglaText.numbers(q2).sorted() && BanglaText.hasNegation(q1) == BanglaText.hasNegation(q2) &&
            similarity(BanglaText.grams(q1.trim().takeLast(40), 3), BanglaText.grams(q2.trim().takeLast(40), 3)) >= 0.7
        return if (same) QuestionMatch.SAME else if (alike >= 0.45) QuestionMatch.RELATED else QuestionMatch.DIFFERENT
    }

    /** SAME only when wording, numbers, "not" and options all agree. Lookalikes stay separate. */
    fun compare(q1: String, o1: List<String>, q2: String, o2: List<String>): QuestionMatch {
        val a = BanglaText.grams(q1, 3)
        val b = BanglaText.grams(q2, 3)
        if (a.isEmpty() || b.isEmpty()) return QuestionMatch.DIFFERENT
        val both = a.count { it in b }
        val alike = both.toDouble() / (a.size + b.size - both)
        if (alike < 0.45) return QuestionMatch.DIFFERENT
        val sameNumbers = BanglaText.numbers(q1).sorted() == BanglaText.numbers(q2).sorted()
        val sameSense = BanglaText.hasNegation(q1) == BanglaText.hasNegation(q2)
        val k1 = o1.map(BanglaText::key).filter { it.isNotEmpty() }.toSet()
        val k2 = o2.map(BanglaText::key).filter { it.isNotEmpty() }.toSet()
        val options = if (k1.isEmpty() || k2.isEmpty()) 0.0 else k1.count { it in k2 }.toDouble() / minOf(k1.size, k2.size)
        return if (alike >= 0.80 && sameNumbers && sameSense && options >= 0.75) QuestionMatch.SAME else QuestionMatch.RELATED
    }
}
