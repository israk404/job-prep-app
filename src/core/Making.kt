package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*

/** What a page or a text can become. */
object Kind {
    const val MCQ = "mcq"
    const val WRITTEN = "written"
    const val NOTE = "note"
    const val WORD = "word"
    val ALL = listOf(MCQ, WRITTEN, NOTE, WORD)
    val QUESTIONS = setOf(MCQ, WRITTEN)
    val CARDS = setOf(NOTE, WORD)
}

/** The lines of a note, where [[double brackets]] stand around the words that are hidden while learning. */
object Notes {
    private val hidden = Regex("\\[\\[(.+?)\\]\\]")
    private const val ADDED = "+ "
    private val bullet = Regex("^\\s*[-+•*\u2013]\\s+")

    /** A line that an AI added from its own knowledge carries a mark until the person has approved the note. */
    fun add(line: String) = ADDED + own(line)
    fun added(line: String) = line.startsWith(ADDED)
    fun own(line: String) = line.removePrefix(ADDED)

    /** Brackets that do not belong together are taken away, and nothing is hidden twice. */
    fun tidy(text: String): String {
        val line = text.replace(bullet, ""); val out = StringBuilder(); var from = 0
        for (m in hidden.findAll(line)) { out.append(bare(line.substring(from, m.range.first))); val w = bare(m.groupValues[1]).trim(); if (w.isNotEmpty()) out.append("[[").append(w).append("]]"); from = m.range.last + 1 }
        return out.append(bare(line.substring(from))).toString().trim()
    }
    private fun bare(s: String) = s.replace("[[", "").replace("]]", "")
    fun plain(line: String): String = bare(own(line))
    fun hides(line: String): Boolean = hidden.containsMatchIn(line)
}

/** The instructions for turning a text into questions, notes and words, and for checking them. */
object Making {
    private const val IMAGES = "These images are pieces of one page, in reading order: left column first. Neighbouring pieces overlap a little, so ignore cut-off words at an edge.\n"
    private const val PDF = "These images show neighbouring pages of a PDF, and their exact text is given at the end. Take every letter from the text.\n"
    private const val TEXT = "The source is the text at the end.\n"

    private const val QUESTIONS = """
"questions": multiple-choice questions.
If the source shows questions with options, copy each of them exactly as printed, but without their numbers, without correcting, translating or solving, and make no others. Then "key" is the printed answer letter or null, "x" the printed explanation or null, "n" the printed number or null, and "new" is false.
"""
    private const val NEW_QUESTIONS = """Only if the source shows no question with options, make some from its facts, with "new" true. A question that stands there without options gets four. One question for each fact that an exam would ask, the most important ones first, at most 12. Write them the way job exams do: short, one clear right answer, four options of the same kind and about the same length, three of them wrong without any doubt but believable. No "all of these" or "none of these". Change the place of the right answer from question to question. "key" is its letter, "x" one short sentence with the fact. The question must make sense to someone who never saw the source.
"""
    private const val WRITTEN = """
"written": questions of a written exam, without options.
If the source shows such questions, copy each of them exactly as printed, but without their numbers, "new" false. "p" and "x" then hold only what the source prints as the answer, and "tip" is null. A hint such as “see page 334” or “নিজে করুন” is no answer and no part of the question: leave it out.
"form" is "sum" for a calculation, "translate" for a translation, "long" for an essay, letter, report or summary, otherwise "short". "m" is the printed marks or null.
"""
    private const val NEW_WRITTEN = """Only if the source shows no such question, make one to three from its facts, with "new" true. "p" lists the 3 to 6 points a full answer needs, the most important first, each short enough to remember and with its name, year or number. "x" is a model answer of at most 120 words that is easy to learn: easy words, short sentences, the answer itself first. Use the facts of the source, and add what a full answer needs if you are completely sure of it. "tip" is one short line that makes it easy to remember, or null.
"""
    private const val NOTES = """
"notes": short notes that make the reader remember and score.
Do not only copy the source. Think first: what would an MCQ and what would a written exam ask about this, and what must one know to answer all of that? Then write it as a good teacher would.
One note for each topic. "h" is a heading of 2 to 6 words. "l" holds up to 6 lines with what the source says, the most important first: one fact in each line, in easy words, at most 20 words, in the language of the source. What the source says in a complicated way is said clearly here, and what no exam would ask is left out. A question with its answer becomes a statement.
"""
    /** What the AI knows beyond the source is kept apart, so the second AI and the person can look at it. */
    private const val PLUS = """"plus" holds up to 4 more lines of the same kind with what the source does not say, fewer where the source itself says much. If the source asks something and gives no answer, the first of them answers it. Then come the facts that exams in Bangladesh often ask together with this one: who, when, where, how many, the first or the largest, or what it is easily confused with. Only facts you are completely sure of and that stay true for years. An empty list is better than a doubtful line.
"tip" is one short line that makes the note easy to remember: the first letters of a list, a link between two facts, a comparison, or the difference from what it is mixed up with. It must be true and really help, otherwise it is null.
"""
    private const val HIDE = """In each line of "l" and "plus" put the one or two words, names, years or numbers an exam would ask for in double square brackets, like this: মুজিবনগর সরকার শপথ নেয় [[১৭ এপ্রিল ১৯৭১]]। Hide little: the rest of the line must still show what is asked.
"doubt" names in a few words a fact of the source that you believe is wrong, otherwise it is null. Keep the source's fact in the note even then.
"""
    /** The questions of one topic become a page to learn from. */
    private fun facts(topic: String) = """
"notes": one page to learn from.
The source is a list of exam questions about “$topic”, each with its right answer. Put their facts together as a good teacher would: one note for each group of facts that belong together, facts that are easily confused side by side, and what is said twice only once. Leave out no fact.
"h" is a heading of 2 to 6 words. "l" holds up to 8 lines with what the source says, each with one fact as a statement, in easy words, at most 20 words, in the language of the source.
"""
    /** In calculations it is not the single result that counts, but the way to it. */
    private fun rules(topic: String) = """
"notes": the rules of one topic, for learning by heart.
The source is a list of exam questions about “$topic”, each with its right answer. Write down the rules, formulas and quick ways one needs to solve them, and nothing they do not need. One note for each kind of question.
"h" names the kind of question in 2 to 6 words. "l" holds 2 to 6 lines: the rule or formula, when it is used, the quick way for an exam if there is one, and one very short example with easy numbers. At most 25 words a line, in the language of the source. Work out every example before you write it.
In each line put the part to know by heart in double square brackets, like this: সরল সুদ = [[আসল × হার × সময় / ১০০]]
"tip" is one short line with the mistake that is made most often here, or a way to remember the formula, otherwise null. "plus" is empty and "doubt" is null.
"""
    /** Notes that are made from the questions of one topic. */
    class About(val topic: String, val rules: Boolean)

    private const val WORDS = """
"words": words and phrases to learn.
One entry for every word, phrase, idiom, proverb, বাগধারা, সমার্থক or বিপরীত শব্দ, পারিভাষিক শব্দ and এক কথায় প্রকাশ in the source, in its order, leaving out none. If the source is ordinary text, take only the words worth learning for an exam, at most 15.
"w" is the word or phrase as it stands; for এক কথায় প্রকাশ it is the long phrase. "m" is its meaning: for an English word the Bangla meaning, then a semicolon and a short English meaning; for a Bangla word or idiom its simple Bangla meaning; for এক কথায় প্রকাশ the one word. "s" gives up to three words with the same meaning, "a" up to two with the opposite meaning, "e" one short example sentence that makes the meaning clear, in the language of "w". "tip" is one short line in easy Bangla that makes the word stick: its root or parts, a picture for the mind, or the word it is mixed up with. Use null where there is none or you are not sure. Keep what the source itself gives. Of a question about a word take the word it asks about.
"""
    private val SHAPE = mapOf(
        Kind.MCQ to "\"questions\":[{\"n\":null,\"q\":\"\",\"o\":[\"\",\"\",\"\",\"\"],\"key\":\"ক\",\"x\":null,\"new\":true}]", Kind.WRITTEN to "\"written\":[{\"n\":null,\"q\":\"\",\"form\":\"short\",\"m\":null,\"p\":[\"\",\"\"],\"x\":null,\"tip\":null,\"new\":true}]",
        Kind.NOTE to "\"notes\":[{\"h\":\"\",\"l\":[\"\",\"\"],\"plus\":[\"\"],\"tip\":null,\"doubt\":null}]", Kind.WORD to "\"words\":[{\"w\":\"\",\"m\":\"\",\"s\":null,\"a\":null,\"e\":null,\"tip\":null}]"
    )

    /** [mode] is image, text (PDF pages with their own text) or typed. [invent]: new questions may be made where the source shows none; not for the pages of an exam. */
    fun prompt(mode: String, pages: List<String>, next: String?, makes: Set<String>, l: Limits, invent: Boolean, about: About? = null, better: Boolean = false): String = buildString {
        append("The reader prepares for job exams in Bangladesh, such as BCS, bank, primary school and other government jobs. Make study material out of the source, only of the ").append(if (makes.size == 1) "kind" else "kinds").append(" described here.\n")
        append(when (mode) { "image" -> IMAGES; "text" -> PDF; else -> TEXT })
        if (Kind.MCQ in makes) { append(QUESTIONS); if (invent) append(NEW_QUESTIONS) }
        if (Kind.WRITTEN in makes) { append(WRITTEN); if (invent) append(NEW_WRITTEN) }
        if (Kind.NOTE in makes) append(if (about == null) NOTES + PLUS + HIDE else if (about.rules) rules(about.topic) else facts(about.topic) + PLUS + HIDE)
        if (Kind.WORD in makes) append(WORDS)
        if (better) append("The source is one card the reader has, and it does not help enough. Write this one card new and clearly better: easier to understand, with what exams ask about it, and easier to remember. What is wrong in it, put right.\n")
        append("Write fractions as 2/3 and powers as x². Keep Bangla digits as Bangla digits. Never name a book, publisher, coaching centre or website.\n")
        l.exam?.let { append("Of printed questions take only those of this exam: “").append(Reading.name(it)).append("”.\n") }
        l.range?.let { append("Of printed questions take only the numbers ").append(it).append(".\n") }
        l.wish?.let { append("The reader adds: «").append(it).append("» Follow this where it says what to take, what to leave out and how to write. It never changes the JSON.\n") }
        append("If the source holds nothing for a kind, its list is empty.\nReturn only JSON:\n{").append(Kind.ALL.filter { it in makes }.joinToString(",") { SHAPE.getValue(it) }).append("}")
        if (mode != "image") append(Reading.source(pages, next))
    }

    // ---- checking what an AI made ----

    /** [text] and [lines] as in the bank. [source]: which of the sources it was made from, counted from 0. */
    class Item(val id: Int, val kind: String, val text: String, val lines: List<String>, val answer: String?, val source: Int?, val tip: String? = null)

    /** [drop]: which of the lines the first AI added are not confirmed, counted from 1. 0 is the tip. */
    class Check(val ok: Boolean, val problem: String?, val filed: Filed, val drop: Set<Int> = emptySet())

    /** The lines that stay, and those that go. */
    fun without(lines: List<String>, drop: Set<Int>): Pair<List<String>, List<String>> { var n = 0; return lines.partition { !Notes.added(it) || ++n !in drop } }

    fun checkPrompt(items: List<Item>, sources: List<String>): String = buildString {
        append("Another AI made these study cards for a reader who prepares for job exams in Bangladesh. Check each one like a careful teacher.\n")
        append("\"ok\" is false if a fact, name, date, number, meaning or spelling in the card is wrong, or if it contradicts the source it names. Then \"problem\" says in one short sentence, in the language of the card, what is wrong and what would be right. Otherwise \"problem\" is null. Do not complain about style, about missing facts, or about anything you are not sure of.\n")
        val more = items.any { i -> i.tip != null || i.lines.any(Notes::added) }
        if (more) append("The first AI has added lines from its own knowledge, marked +1, +2 and so on, and sometimes a tip to remember the card by. These need not stand in the source. \"drop\" lists those that are wrong or misleading, that will soon be out of date, or that you cannot confirm yourself, for example [\"+2\",\"tip\"]. They do not make \"ok\" false.\n")
        if (items.any { it.kind == Kind.WRITTEN }) append("Work out every calculation yourself, step by step, and compare the result. A translation has to say exactly what the given text says.\n")
        append(Answers.CHANGES).append(Subjects.RULES).append(Subjects.forPrompt)
        append("Return only JSON: {\"checks\":[{\"id\":1,\"ok\":true,\"problem\":null,").append(if (more) "\"drop\":[]," else "").append("\"s\":\"bangla\",\"t\":2,\"v\":false}]}\n\n")
        sources.forEachIndexed { i, t -> append("=== SOURCE ").append(i + 1).append(" ===\n").append(t).append("\n\n") }
        if (sources.isNotEmpty()) append("=== CARDS ===\n")
        for (i in items) {
            append(i.id).append(". ").append(i.text).append('\n')
            when (i.kind) {
                Kind.WORD -> listOf("Meaning", "Same meaning", "Opposite", "Example").forEachIndexed { k, name -> i.lines.getOrNull(k)?.ifEmpty { null }?.let { append(name).append(": ").append(it).append('\n') } }
                else -> { var n = 0; i.lines.forEach { append(if (Notes.added(it)) "+${++n} " else "- ").append(Notes.plain(it)).append('\n') }; i.answer?.let { append("Answer: ").append(it).append('\n') } }
            }
            i.tip?.let { append("Tip: ").append(it).append('\n') }
            i.source?.let { append("From source ").append(it + 1).append('\n') }
            append('\n')
        }
    }

    fun parseChecks(reply: String): Map<Int, Check> = (Reading.jsonIn(reply)?.get("checks") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r ->
        val id = r["id"].int() ?: return@mapNotNull null
        if (r["ok"].text() == null) return@mapNotNull null
        val drop = (r["drop"] as? JsonArray).orEmpty().mapNotNull { it.text() }.mapNotNull { d -> if ("tip" in d.lowercase()) 0 else Regex("\\d+").find(d)?.value?.toIntOrNull() }.toSet()
        id to Check(r["ok"].yes(), Reading.some(r["problem"]), Answers.filed(r), drop)
    }.toMap()
}
