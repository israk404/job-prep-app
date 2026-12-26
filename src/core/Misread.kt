package com.israk.jobprep.core

/** Knows ordinary Bangla words: from a word list, and from the questions the person has approved. */
class Words(private val load: () -> List<String>) {
    private val list: Set<String> by lazy { runCatching { load().mapTo(HashSet(60_000)) { BanglaText.tidy(it.trim()) } }.getOrDefault(HashSet()) }

    private companion object {
        val ENDINGS = listOf("গুলোর", "গুলো", "গুলি", "দের", "টির", "টিকে", "টিতে", "টি", "টা", "কেই", "কে", "এর", "ের", "েই", "রই", "তে", "ে", "র", "ই", "ও", "য়", "য়ের", "ায়").map(BanglaText::tidy).sortedByDescending { it.length }
    }

    /** [bank]: how many approved questions hold a word. One could be a misread letter, two are not. */
    fun known(word: String, bank: Map<String, Int> = emptyMap()): Boolean {
        fun has(w: String) = w in list || (bank[w] ?: 0) >= 2
        return has(word) || ENDINGS.any { e -> word.length - e.length >= 3 && word.endsWith(e) && has(word.dropLast(e.length)) }
    }
}

/** Decides which questions need a second look, by comparing the AI's text with the phone's own offline reading. */
object Misread {
    private val language = Regex(
        BanglaText.tidy("শুদ্ধ|বানান|সন্ধি|প্রত্যয়|সমার্থক|বিপরীত|সমাস|উপসর্গ|ধ্বনি|প্রতিশব্দ|কারক") + "|spelling|spelt|synonym|antonym",
        RegexOption.IGNORE_CASE
    )

    /** Words in the AI's text that none of the offline readings contains. */
    fun unseenWords(question: String, options: List<String>, offline: List<String>): List<String> {
        val seen = offline.flatMapTo(HashSet()) { BanglaText.words(it) }
        return (listOf(question) + options).flatMap(BanglaText::words).filter { it !in seen }.distinct()
    }

    /** Written where a question's doubtful words would stand, when nothing could be compared with its text yet. */
    const val NOT_COMPARED = "?"

    fun identicalOptions(options: List<String>): Boolean {
        val k = options.map { BanglaText.asciiDigits(BanglaText.tidy(it)).filterNot(Char::isWhitespace).lowercase() }.filter { it.isNotEmpty() }
        return k.toSet().size < k.size
    }

    /** One wrong letter changes the answer in these. */
    fun isLanguageQuestion(question: String): Boolean = language.containsMatchIn(BanglaText.tidy(question))

    fun needsSecondLook(question: String, options: List<String>, offline: List<String>): Boolean =
        identicalOptions(options) || isLanguageQuestion(question) || unseenWords(question, options, offline).isNotEmpty()

    /** How many options most questions of a page have, or 0 when nothing can be said. */
    fun usual(options: List<List<String>>): Int = options.map { o -> o.count(String::isNotBlank) }.filter { it > 1 }.let { all -> all.groupingBy { it }.eachCount().maxByOrNull { it.value }?.takeIf { it.value >= 3 && it.value >= 0.7 * all.size }?.key ?: 0 }

    /** An AI sometimes leaves options out, above all when they stand beside each other. */
    fun lacksOptions(options: List<String>, usual: Int = 0): Boolean = options.count(String::isNotBlank) < maxOf(2, usual)

    /** True when two readings of a question say the same thing. */
    fun agree(q1: String, o1: List<String>, q2: String, o2: List<String>): Boolean =
        exactly(q1) == exactly(q2) && o1.size == o2.size && o1.indices.all { exactly(o1[it]) == exactly(o2[it]) }

    data class Merged(val question: String, val options: List<String>, val sure: Boolean)

    /** Joins two readings. Where they differ, the one the phone's own reading supports wins. */
    fun merge(q1: String, o1: List<String>, q2: String, o2: List<String>, offline: List<String>): Merged {
        var sure = true
        fun pick(a: String, b: String): String {
            if (exactly(a) == exactly(b)) return a
            val ua = unseenWords(a, emptyList(), offline).size
            val ub = unseenWords(b, emptyList(), offline).size
            if (offline.isEmpty() || ua == ub) sure = false
            return if (ub < ua) b else a
        }
        val q = pick(q1, q2)
        if (o1.size != o2.size) {
            // One reading has left something out. The longer list is right when it holds the other one too.
            val (long, short) = if (o2.size > o1.size) o2 to o1 else o1 to o2
            val fits = short.filter(String::isNotBlank).map(::exactly).let { s -> long.map(::exactly).containsAll(s) }
            if (!fits && !lacksOptions(o1)) return Merged(q1, o1, false)
            return Merged(q, long, sure && fits && long.none(String::isBlank) && offline.isNotEmpty() && unseenWords("", long, offline).isEmpty() && !identicalOptions(long))
        }
        val o = o1.indices.map { pick(o1[it], o2[it]) }
        return Merged(q, o, sure && !identicalOptions(o))
    }

    /** Letters, digits and signs, without spaces: two texts that differ in this say something else. */
    fun exactly(s: String) = BanglaText.asciiDigits(BanglaText.tidy(s)).lowercase()
        .filter { it.isLetterOrDigit() || it in '\u0980'..'\u09FF' || it in "+-<>/%√²³=" }
}
