package com.israk.jobprep.core

data class PageNumbers(val heading: ExamHeading?, val numbers: List<Int?>, val file: Long = 0)

/** Questions that belong to one exam. [heading] is null when no page showed the name, so the app must ask. */
data class ExamGroup(val heading: ExamHeading?, val questions: List<Pair<Int, Int>>)

/** Works out which questions belong together when only some pages show the exam name. */
object Exams {
    /** Between photos a jump in the numbers may mean another exam. Inside one file it is only a page left out. */
    private const val GAP = 5
    private const val GAP_IN_FILE = 60
    /** Columns are not always listed in order. */
    private const val STEP_BACK = 6

    /** Pairs in the result are (page index, question index on that page). */
    fun group(pages: List<PageNumbers>): List<ExamGroup> {
        val groups = mutableListOf<Pair<ExamHeading?, MutableList<Pair<Int, Int>>>>()
        var top: Int? = null
        var file: Long? = null
        val low = HashSet<Int>()
        pages.forEachIndexed { p, page ->
            var headingUsed = page.heading == null
            // When numbering starts again on this page, the heading belongs to that place.
            val restart = page.numbers.indexOfFirst { it != null && it <= 3 }
            page.numbers.forEachIndexed { i, n ->
                val before = top
                val gap = if (file == page.file) GAP_IN_FILE else GAP
                val continues = groups.isNotEmpty() && (n == null || before == null || (n in (before - STEP_BACK)..(before + gap) && n !in low))
                val startsNamedExam = !headingUsed && (if (restart >= 0) i == restart else n == null || !continues)
                if (startsNamedExam) {
                    headingUsed = true
                    if (groups.isNotEmpty() && goesOn(groups.last().first, page.heading) && continues) groups.last().second += p to i
                    else { groups += page.heading to mutableListOf(p to i); top = null; low.clear() }
                } else if (continues) groups.last().second += p to i
                else { groups += null to mutableListOf(p to i); top = null; low.clear() }
                file = page.file
                if (n != null) { top = maxOf(top ?: n, n); if (n <= 3) low += n }
            }
        }
        return groups.map { ExamGroup(it.first, it.second) }
    }

    /** The number of a BCS exam, however it is written, and whether it is the written part. A BCS has the same number only once. */
    private fun bcs(name: String): Pair<Int, Boolean>? {
        val t = BanglaText.asciiDigits(BanglaText.tidy(name))
        val n = BCS.find(t)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return n to WRITTEN.containsMatchIn(t)
    }
    private val BCS = Regex("(\\d{1,2})\\s*(?:st|nd|rd|th|" + listOf("তম", "ম", "য়", "র্থ", "শ").joinToString("|") { BanglaText.tidy(it) } + ")?[\\s_-]*(?:B\\.?C\\.?S|" + BanglaText.tidy("বিসিএস") + "|" + BanglaText.tidy("বি.সি.এস").replace(".", "\\.") + ")", RegexOption.IGNORE_CASE)
    private val WRITTEN = Regex("written|" + BanglaText.tidy("লিখিত"), RegexOption.IGNORE_CASE)

    private fun alike(a: ExamHeading, b: ExamHeading) = Repeats.similarity(BanglaText.grams(title(a), 3), BanglaText.grams(title(b), 3)) >= 0.8

    fun sameExam(a: ExamHeading?, b: ExamHeading?): Boolean {
        if (a == null || b == null) return false
        val x = bcs(title(a)); val y = bcs(title(b))
        return if (x != null && y != null) x == y else a.year == b.year && alike(a, b)
    }

    /** For names the person wrote or chose: only the very same name and year mean the same exam. */
    fun exactly(a: ExamHeading, b: ExamHeading): Boolean {
        val x = bcs(title(a)); val y = bcs(title(b))
        return if (x != null && y != null) x == y else a.year == b.year && BanglaText.key(title(a)) == BanglaText.key(title(b))
    }

    /** Where the question numbers simply go on, a heading without the year still means the same exam. */
    private fun goesOn(a: ExamHeading?, b: ExamHeading?) = sameExam(a, b) || (a != null && b != null && (a.year == null || b.year == null) && alike(a, b))

    fun title(e: ExamHeading): String = listOfNotNull(e.name, e.post).joinToString(" ")

    /** An exam named in a file name or PDF title, such as "44th BCS - Preli". */
    fun fromFileName(name: String): String? {
        val m = Regex("(\\d{1,2})\\s*(?:st|nd|rd|th|তম)[\\s_-]*(BCS|বিসিএস)", RegexOption.IGNORE_CASE).find(BanglaText.asciiDigits(name)) ?: return null
        val part = when {
            Regex("written|লিখিত", RegexOption.IGNORE_CASE).containsMatchIn(name) -> " Written"
            Regex("preli|প্রিলি", RegexOption.IGNORE_CASE).containsMatchIn(name) -> " Preliminary"
            else -> ""
        }
        val n = m.groupValues[1].toInt()
        val end = if (n in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
        return "$n$end BCS$part"
    }
}
