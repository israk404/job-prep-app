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
                    if (groups.isNotEmpty() && sameExam(groups.last().first, page.heading) && continues) groups.last().second += p to i
                    else { groups += page.heading to mutableListOf(p to i); top = null; low.clear() }
                } else if (continues) groups.last().second += p to i
                else { groups += null to mutableListOf(p to i); top = null; low.clear() }
                file = page.file
                if (n != null) { top = maxOf(top ?: n, n); if (n <= 3) low += n }
            }
        }
        return groups.map { ExamGroup(it.first, it.second) }
    }

    fun sameExam(a: ExamHeading?, b: ExamHeading?): Boolean =
        a != null && b != null && a.year == b.year && Repeats.similarity(BanglaText.grams(title(a), 3), BanglaText.grams(title(b), 3)) >= 0.8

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
