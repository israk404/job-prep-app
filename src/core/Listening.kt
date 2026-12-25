package com.israk.jobprep.core

import kotlinx.serialization.json.*

/** Turns questions, notes and words into something the phone's voice can read: short pieces, each in its own language, with a pause before the answer. */
object Listening {
    /** A piece of speech in one language. */
    class Said(val text: String, val english: Boolean)

    private val latin = Regex("[A-Za-z][A-Za-z0-9 ,.'’:()-]*[A-Za-z.)]|[A-Za-z]")
    private val bangla = Regex("[\\u0980-\\u09FF]")
    private val blank = Regex("[_…]{2,}|\\.{3,}|-{3,}")
    private val noise = Regex("[*#|<>\\[\\]{}“”\"‘’`]")
    private val spaces = Regex("\\s+")

    private fun any(vararg w: String) = Regex(w.joinToString("|") { BanglaText.tidy(it) }, RegexOption.IGNORE_CASE)
    /** Spelling cannot be heard. */
    private val spelling = any("বানান", "\\bspel(?:l|t)")
    /** Questions that mean nothing without their options. */
    private val pointing = any("নিচের", "নীচের", "নিম্নের", "নিম্নলিখিত", "নিম্নোক্ত", "ব্যতিক্রম", "কোনটি (?:শুদ্ধ|সঠিক|সত্য|ভুল|অশুদ্ধ|মিথ্যা)", "(?:শুদ্ধ|সঠিক|সত্য|ভুল|অশুদ্ধ|মিথ্যা) (?:বাক্য )?কোনটি", "কোনটি [^?]{0,40}নয়", "\\b(?:which|what) (?:of|one)\\b", "\\bfollowing\\b", "\\bcorrect\\b")
    /** Answers that speak about the other options. */
    private val pointed = any("সব(?:গুলো|গুলি| ?কয়টি|কটি)", "উভয়", "কোনোটি", "কোনটিই নয়", "\\b(?:all|none|both|neither) of\\b")

    /** Bangla and English words are read by different voices, so a mixed sentence is cut where the script changes. */
    fun split(text: String): List<Said> {
        val hasBangla = bangla.containsMatchIn(text)
        val clean = Notes.plain(text).replace(blank, if (hasBangla) " খালি ঘর " else " blank ").replace(noise, " ").replace(spaces, " ").trim()
        if (clean.none { it.isLetterOrDigit() }) return emptyList()
        if (!hasBangla) return listOf(Said(clean, clean.any { it in 'a'..'z' || it in 'A'..'Z' }))
        val out = mutableListOf<Said>(); var from = 0
        fun add(s: String, english: Boolean) { val t = s.trim().trim(',', ';', '-', ' '); if (t.any { it.isLetterOrDigit() }) out += Said(t, english) else if (out.isNotEmpty() && t.isNotEmpty()) out[out.size - 1] = Said(out.last().text + t, out.last().english) }
        for (m in latin.findAll(clean)) { add(clean.substring(from, m.range.first), false); add(m.value, true); from = m.range.last + 1 }
        add(clean.substring(from), false)
        return out
    }

    /** [ask] is read first, then comes the pause, then [reply]. */
    class Item(val id: Long, val show: String, val answer: String, val ask: List<Said>, val reply: List<Said>)

    /** Null for what cannot be understood by ear alone, such as calculations and drawings. */
    fun item(q: Question): Item? {
        if (q.picture || q.subject in Similar.SUBJECTS) return null
        fun item(show: String, answer: String, ask: List<Said>, reply: List<Said>) = if (ask.isEmpty() || reply.isEmpty()) null else Item(q.id, show, answer, ask, reply)
        return when (q.kind) {
            Kind.MCQ -> q.answer?.let(q.options::getOrNull)?.takeIf { !spelling.containsMatchIn(BanglaText.tidy(q.text)) }?.let { a ->
                val all = pointing.containsMatchIn(BanglaText.tidy(q.text)) || pointed.containsMatchIn(BanglaText.tidy(a))
                // Each option ends like a sentence, so they do not run into each other.
                if (all) item(q.text + q.options.joinToString("") { "\n– $it" }, a, split(q.text) + q.options.flatMap(::split).map { Said(it.text + if (it.english) "." else "।", it.english) }, split(a)) else item(q.text, a, split(q.text), split(a))
            }
            Kind.WORD -> q.options.firstOrNull()?.let { m -> item(q.text, m, split(q.text), split(m.replace(";", ",")) + q.options.getOrNull(3).orEmpty().let(::split)) }
            Kind.NOTE -> item(q.text, q.options.joinToString("\n") { Notes.plain(it) }, split(q.text), q.options.flatMap(::split))
            else -> q.explanation?.takeIf { Written.form(q) == Written.SHORT }?.let { item(q.text, it, split(q.text), split(it)) }
        }
    }

    private fun json(l: List<Said>) = buildJsonArray { l.forEach { addJsonObject { put("t", it.text); put("e", it.english) } } }
    fun json(i: Item) = buildJsonObject { put("id", i.id); put("show", i.show); put("answer", i.answer); put("ask", json(i.ask)); put("reply", json(i.reply)) }
}
