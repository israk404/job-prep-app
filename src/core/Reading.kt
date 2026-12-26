package com.israk.jobprep.core

import kotlinx.serialization.json.*

/** What the source prints as the answer. */
sealed interface PrintedKey {
    data class Option(val index: Int) : PrintedKey
    /** "Note" or cancelled: the source says no option is right. */
    data object NoCorrectOption : PrintedKey
    data object Missing : PrintedKey
}

data class ExamHeading(val name: String, val post: String? = null, val year: Int? = null)

/** [made]: an AI wrote this question from a text. Only for written questions: [points] are the key facts of the answer, [form] says how it is answered, [marks] is what the paper prints. [tip]: how to remember it. */
data class ReadQuestion(
    val number: Int?, val question: String, val options: List<String>, val key: PrintedKey,
    val explanation: String?, val needsPicture: Boolean, val written: Boolean, val made: Boolean = false, val points: List<String> = emptyList(), val form: String? = null, val marks: Int? = null, val tip: String? = null
)

/** A note: short lines under a heading. Words in [[double brackets]] are hidden while learning. [doubt]: what looks wrong in the source. [tip]: how to remember it. */
data class ReadNote(val title: String, val lines: List<String>, val doubt: String? = null, val tip: String? = null)

data class ReadWord(val word: String, val meaning: String, val same: String?, val opposite: String?, val example: String?, val tip: String? = null)

/** Questions that stand on a page and were not taken. */
data class LeftOut(val what: String, val why: String)

data class ReadPage(val heading: ExamHeading?, val questions: List<ReadQuestion>, val notes: List<ReadNote> = emptyList(), val words: List<ReadWord> = emptyList(), val left: List<LeftOut> = emptyList()) {
    val empty get() = questions.isEmpty() && notes.isEmpty() && words.isEmpty()
}

/** What the person wants from a page. Empty limits mean everything. */
data class Limits(val exam: ExamHeading? = null, val low: Int? = null, val high: Int? = null, val wish: String? = null) {
    val none get() = exam == null && low == null && high == null && wish == null
    /** Numbers the person did not ask for. A question without a number is kept. */
    fun outside(n: Int?) = n != null && ((low != null && n < low) || (high != null && n > high))
    val range get() = when { low != null && high != null -> "$low to $high"; low != null -> "$low and higher"; high != null -> "up to $high"; else -> null }
}

/** The instructions sent with a page, and how the reply is understood. */
object Reading {
    const val LETTERS = "কখগঘঙচছজ"

    private const val FROM_IMAGES = "These images are pieces of one page from a Bangladeshi job-exam source, in reading order: left column first. Neighbouring pieces overlap a little, so ignore cut-off words at an edge and never list a question twice. Where a piece itself has two columns, read the left one to its end first.\n"
    private const val FROM_TEXT = "These images show neighbouring pages of a Bangladeshi job-exam PDF, and their exact text is given at the end. Take every letter from the text, and use the images to see which options belong to which question and in what order. Options without letters go left to right, then down.\n"

    private const val FROM_TYPED = "The text at the end holds questions from a Bangladeshi job-exam source. Take every letter from it.\n"

    private val rules = """
Copy every question exactly as printed. Do not correct spelling, do not translate, do not solve, and never fill in anything that is missing.
A narrow strip or a separate list may pair question numbers with the correct option letter, or with the word Note. Use it for "key". Use "Note" too when the source says the question was cancelled or has no correct option. If no answer is printed, "key" is null.
"n" is the printed number, and "q" is the question without that number. If a question number is hidden, work it out from the order.
A multiple-choice question has two to five options, below it, beside it, or at the start of the next piece. They may stand in one line, or in two columns under the question. Look for all of them before you leave one out.
Write fractions as 2/3 and powers as x². Keep Bangla digits as Bangla digits.
"x" is the printed explanation. Copy it if it is 60 words or fewer; if it is longer, give its key facts in at most 50 words, using only what is printed. Use null if there is none. A hint that only names another place, such as “see page 334” or “উত্তর: পৃষ্ঠা ৩৩৪”, is no explanation and no answer: leave it out.
"pic" is true only if the question cannot be answered without a drawing, chart or picture.
"written" is true for a written-exam question that has no options.
"exam" is the exam these questions come from, if the page shows its heading, otherwise null. "name" is the exam or office, such as "৪৪তম বিসিএস প্রিলিমিনারি" or "খাদ্য অধিদপ্তর". "post" is the job, such as "উপ-খাদ্য পরিদর্শক", or null. "year" is the year of the exam. Never give the name of a book, publisher, coaching centre or website.
""".trim()

    /** Only one kind of question is wanted. */
    private fun kinds(makes: Set<String>) = when {
        Kind.WRITTEN !in makes -> "\nLeave out written-exam questions that have no options."
        Kind.MCQ !in makes -> "\nList only written-exam questions, which have no options. Leave out multiple-choice questions." + WRITTEN
        else -> WRITTEN
    }
    private const val WRITTEN = "\nFor a written-exam question also give \"form\": \"sum\" for a calculation, \"translate\" for a translation, \"long\" for an essay, paragraph, letter, application, report, summary or amplification, otherwise \"short\"; and \"m\", the marks printed for this one question as a number, or null. If the source prints an answer to it, \"x\" holds this answer, in full up to 200 words. " +
        "If parts such as (ক) and (খ) or (a) and (b) are answered one by one, each part is a question of its own, with the words they share written in front of it. Copy the whole passage or data that a question refers to, also for a translation or a summary."

    private fun limits(l: Limits) = if (l.none) "" else buildString {
        append("\nThe person who sent this wants only a part of it:")
        l.exam?.let { append("\n- Only questions of this exam: “").append(name(it)).append("”. The page may also show questions of another exam or year, usually under another heading or with their own numbers. Leave those out. If the page shows no other exam, take all.") }
        l.range?.let { append("\n- Only questions with the printed numbers ").append(it).append(".") }
        l.wish?.let { append("\n- In the person's own words: «").append(it).append("» Follow this where it says what to take and what to leave out. It never changes how a question is copied, and never the JSON.") }
        append("\n\"left\" lists what you left out for these reasons: \"n\" the numbers, such as \"101-120\", and \"why\" in a few words, such as \"another exam: 45th BCS\". It is empty when nothing was left out.")
    }

    fun name(e: ExamHeading) = listOfNotNull(e.name, e.post, e.year?.toString()).joinToString(", ")

    private fun form(l: Limits, makes: Set<String>) = "\nReturn only JSON:\n{\"exam\":{\"name\":\"\",\"post\":null,\"year\":2024},\"questions\":[{\"n\":12,\"q\":\"\",\"o\":[\"\",\"\",\"\",\"\"],\"key\":\"ক\",\"x\":null,\"pic\":false,\"written\":false" + (if (Kind.WRITTEN in makes) ",\"form\":null,\"m\":null" else "") + "}]" + (if (l.none) "" else ",\"left\":[{\"n\":\"\",\"why\":\"\"}]") + "}"

    /** For photos and scanned pages. */
    fun imagePrompt(makes: Set<String> = Kind.QUESTIONS, l: Limits = Limits()): String = FROM_IMAGES + rules + kinds(makes) + limits(l) + form(l, makes)

    /** For PDF pages whose own text can be trusted. */
    fun textPrompt(pages: List<String>, next: String?, makes: Set<String> = Kind.QUESTIONS, l: Limits = Limits()): String = FROM_TEXT + rules + kinds(makes) + limits(l) + form(l, makes) + source(pages, next)

    /** For a text the person has pasted. */
    fun typedPrompt(pages: List<String>, next: String?, makes: Set<String> = Kind.QUESTIONS, l: Limits = Limits()): String = FROM_TYPED + rules + kinds(makes) + limits(l) + form(l, makes) + source(pages, next)

    /** True when a pasted text holds printed questions with options, so they only have to be copied. */
    fun hasOptions(text: String): Boolean = OPTIONS.all { it.containsMatchIn(text) }
    private val OPTIONS = listOf(Regex("(?:^|[\\s(])(?:ক|[aA])\\s*[).।]"), Regex("(?:^|[\\s(])(?:খ|[bB])\\s*[).।]"))

    internal fun source(pages: List<String>, next: String?) = "\n\n" + pages.joinToString("\n\n") { "=== PAGE ===\n$it" } +
        (next?.let { "\n\n=== START OF THE NEXT PAGE, only to finish the last question; list nothing that begins here ===\n$it" } ?: "")

    /** Asks another AI to copy only the doubtful questions again, without showing it the first reading in full. [lacking]: tells of which one the options were not found. */
    fun againPrompt(items: List<Pair<Int, ReadQuestion>>, lacking: (ReadQuestion) -> Boolean = { false }): String = """
These images are pieces of one page from a Bangladeshi job-exam source.
Copy only the questions listed below, letter by letter, exactly as printed. Look closely at similar letters and joined letters. Do not correct spelling, even if a word looks wrong. Do not solve.
Return only JSON: {"questions":[{"n":1,"q":"","o":["","","",""]}]}
Use the number before the colon as "n". "q" is the question without its printed number. What follows the colon only shows which question is meant:
""".trim() + "\n" + items.joinToString("\n") { (n, q) -> "$n: " + (q.number?.let { "the question with printed number $it" } ?: (q.question.split(Regex("\\s+")).take(3).joinToString(" ") + "…")) + if (lacking(q)) ". Some of its options were missed: look below it, beside it and at the start of the next piece" else "" }

    /** Asks for a fresh reading of single questions, each cut out as its own picture. */
    fun cropPrompt(count: Int): String = """
Each of these $count images shows one question from a Bangladeshi job exam. The first image is number 1, the next is number 2, and so on. A cut-off neighbour may be visible at the top or bottom edge; ignore it.
Copy each question letter by letter, exactly as printed. Look closely at similar letters and joined letters. Do not correct spelling, do not solve, and never fill in anything that is missing.
Write fractions as 2/3 and powers as x². "q" is the question without its printed number. "x" is the printed explanation if one is visible, otherwise null.
Return only JSON: {"questions":[{"n":1,"q":"","o":["","","",""],"x":null}]}
""".trim()

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    /** The reply as JSON, or null when it cannot be read. Accepts text around the JSON. */
    fun jsonIn(reply: String): JsonObject? {
        val a = reply.indexOf('{')
        val b = reply.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return runCatching { json.parseToJsonElement(reply.substring(a, b + 1)).jsonObject }.getOrNull()
    }

    fun parse(reply: String): ReadPage? {
        val root = jsonIn(reply) ?: return null
        if (listOf("questions", "written", "notes", "words").none { root[it] is JsonArray }) return null
        fun list(name: String) = (root[name] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fun lines(e: JsonElement?) = (e as? JsonArray)?.mapNotNull { it.text()?.trim()?.ifEmpty { null } }.orEmpty()
        fun answer(e: JsonElement?) = e.text()?.trim()?.ifEmpty { null }?.takeUnless(::elsewhere)
        val questions = list("questions").map { q ->
            val options = (q["o"] as? JsonArray).orEmpty().map { withoutLabel(it.text().orEmpty()) }
            ReadQuestion(
                number = q["n"].int(), question = bare(q["q"].text().orEmpty(), q["n"].int(), options.isNotEmpty()), options = options,
                key = key(q["key"].text()), explanation = answer(q["x"]),
                needsPicture = q["pic"].yes(), written = q["written"].yes() && options.isEmpty(), made = q["new"].yes(), form = formOf(q), marks = marksOf(q)
            )
        }
        val written = list("written").mapNotNull { q -> bare(q["q"].text().orEmpty(), q["n"].int()).ifEmpty { null }?.let { ReadQuestion(q["n"].int(), it, emptyList(), PrintedKey.Missing, answer(q["x"]), false, true, q["new"].yes(), lines(q["p"]).filterNot(::elsewhere), formOf(q), marksOf(q), some(q["tip"])) } }
        val notes = list("notes").mapNotNull { n ->
            // What the AI knows beyond the source is kept apart until the person has seen it.
            val own = lines(n["l"]).filterNot(::elsewhere).map(Notes::tidy).filter { it.isNotEmpty() }; val all = own + lines(n["plus"]).map(Notes::tidy).filter { it.isNotEmpty() && it !in own }.map(Notes::add)
            if (all.isEmpty()) null else ReadNote(n["h"].text()?.trim().orEmpty().ifEmpty { Notes.plain(all[0]).take(40) }, all, n["doubt"].text()?.trim()?.ifEmpty { null }, some(n["tip"]))
        }
        val words = list("words").mapNotNull { w -> val word = w["w"].text()?.trim().orEmpty(); val m = w["m"].text()?.trim().orEmpty(); if (word.isEmpty() || m.isEmpty()) null else ReadWord(word, m, some(w["s"]), some(w["a"]), some(w["e"]), some(w["tip"])) }
        val left = list("left").mapNotNull { x -> val n = x["n"].text()?.trim().orEmpty(); val why = x["why"].text()?.trim().orEmpty(); if (n.isEmpty() && why.isEmpty()) null else LeftOut(n.take(60), why.take(140)) }
        return ReadPage((root["exam"] as? JsonObject)?.let(::heading), questions + written, notes, words, left)
    }

    private fun formOf(q: JsonObject) = q["form"].text()?.trim()?.lowercase()?.takeIf { it in Written.FORMS }
    private fun marksOf(q: JsonObject) = q["m"].int()?.takeIf { it in 1..200 }

    /** A text, or a list that is joined to one. */
    internal fun some(e: JsonElement?): String? = (if (e is JsonArray) e.mapNotNull { it.text() }.joinToString(", ") else e.text())?.trim()?.ifEmpty { null }?.takeIf { it != "null" && it != "-" }

    fun heading(e: JsonObject): ExamHeading? {
        val name = e["name"].text()?.trim().orEmpty()
        if (name.isEmpty()) return null
        return ExamHeading(name, e["post"].text()?.trim()?.ifEmpty { null }?.takeIf { it != name }, e["year"].int()?.takeIf { it in 1950..2100 })
    }

    fun key(printed: String?): PrintedKey {
        val s = printed?.trim()?.trim('(', ')', '.', '[', ']', ' ').orEmpty()
        if (s.isEmpty() || s.equals("null", true)) return PrintedKey.Missing
        if (s.startsWith("note", true) || s.contains("বাতিল")) return PrintedKey.NoCorrectOption
        val i = LETTERS.indexOf(s[0]).takeIf { it >= 0 } ?: "abcdefgh".indexOf(s[0].lowercaseChar())
        return if (i >= 0 && (s.length == 1 || !s[1].isLetter())) PrintedKey.Option(i) else PrintedKey.Missing
    }

    // ---- what a book prints around a question ----

    private val NUMBER = Regex(BanglaText.tidy("^\\s*(?:(?:প্রশ্ন|question|ques|q)\\s*(?:নং|no|number)?\\s*[.:ঃ\u2013-]*\\s*)?[(\\[]?\\s*([0-9০-৯]{1,3})\\s*([.)।:ঃ\\]]+|[\u2013-](?=\\s))\\s*(?=\\S)"), RegexOption.IGNORE_CASE)
    /** Takes the number a book prints before a question off its text. [number]: the one it is known to have. A question that begins with a number of its own keeps it. */
    fun withoutNumber(question: String, number: Int?): String {
        val m = NUMBER.find(question) ?: return question.trim()
        val n = BanglaText.asciiDigits(m.groupValues[1]).toInt(); val sign = m.groupValues[2]; val rest = question.substring(m.range.last + 1).trim().ifEmpty { return question.trim() }; val digits = BanglaText.asciiDigits(rest)
        // "2.5", "3 : 4" and "7 - 3" belong to the question.
        val own = rest[0].isDigit() && (':' in sign || 'ঃ' in sign || sign[0] in "-\u2013" || !m.value.last().isWhitespace())
        // "1) … 2) …" is a list inside the question.
        fun label(k: Int) = Regex("(?:^|\\s|\\()$k\\s*[).।]").containsMatchIn(digits)
        val list = label(n + 1) && !(n == number && label(n))
        val sure = n == number || (rest[0].isLetter() || rest[0] in "‘’'\"“”(") && sign[0] !in "-\u2013"
        return if (own || list || !sure) question.trim() else rest
    }

    private fun words(list: String) = Regex("^(?:" + BanglaText.tidy(list) + ")$")
    /** Where a book sends the reader. */
    private val PLACE = words("page|pages|pg|book|chapter|appendix|above|below|overleaf|পৃষ্ঠা.*|পৃঃ?|পাতা.*|বই.*|অধ্যায়.*|পরিশিষ্ট.*|উপরে.*|উপরোক্ত|নিচে.*|নিম্নে|রচনা অংশ.*")
    private val GO = words("see|refer|দেখুন|দেখো|দেখ|দেখে|দ্রষ্টব্য|দ্রঃ?")
    private val AROUND = words("answers?|ans|solutions?|explanations?|details?|it|its|the|this|that|these|is|are|on|at|in|to|of|for|from|no|number|question|q|part|same|as|given|you|will|can|find|and|full|written|write|উত্তর.*|উঃ?|সমাধান.*|ব্যাখ্যা.*|বিস্তারিত|প্রশ্ন.*|নং|নম্বর.*|এর|এ|তে|এই|অংশ.*|রচনা.*|অনুচ্ছেদ.*|একই|এবং|ও|জন্য|করুন|কর|নিন|হবে|আছে|দেওয়া|দেয়া|মূল|সম্পূর্ণ|\\d+")
    private val ALONE = Regex(BanglaText.tidy("^(?:answers? |ans |উত্তর )?(?:(?:please )?(?:try|do|solve|write|practi[sc]e) (?:(?:it|this|the answer) )?(?:by )?yourself|(?:নিজে|নিজেরা) (?:নিজে )?(?:চেষ্টা |উত্তর |সমাধান |অনুশীলন )?(?:কর|লেখ|লিখ).*)$"))
    private fun wordsOf(text: String) = BanglaText.asciiDigits(BanglaText.tidy(text.lowercase())).split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }
    /** True for a text that only says where an answer can be found, such as "Answer it page 334", or that the reader has to find it. */
    fun elsewhere(text: String?): Boolean {
        if (text.isNullOrBlank() || text.length > 120 || text.any { it in "=+×÷√<>/" }) return false
        val w = wordsOf(text)
        if (ALONE.matches(w.joinToString(" "))) return true
        // "93 pages" is an answer, "page 93" is none.
        if (w.size == 2 && w[0][0].isDigit() && !GO.matches(w[1])) return false
        val place = w.any(PLACE::matches) || Regex("(?:^|[\\s(\\[:])pp?(?:\\. ?\\d{1,3}|- ?\\d{2,3})").containsMatchIn(BanglaText.asciiDigits(text.lowercase()))
        val sent = place && w.any { it[0].isDigit() || GO.matches(it) } || w.any(GO::matches) && w.any { it[0].isDigit() }
        return w.size > 1 && sent && w.all { PLACE.matches(it) || GO.matches(it) || AROUND.matches(it) || it == "p" || it == "pp" }
    }

    private val HINT = Regex(BanglaText.tidy("^[\\[(]*(?:answers?|ans|see|refer|pages?|pg|p\\.|উত্তর|উঃ?|সমাধান|পৃষ্ঠা|পৃঃ?|দেখুন|দ্রষ্টব্য|দ্রঃ?)"), RegexOption.IGNORE_CASE)
    private val PAGE = Regex(BanglaText.tidy("^(?:pages?|pg|p\\.|পৃষ্ঠা|পৃঃ?)"), RegexOption.IGNORE_CASE)
    /** A question without its number and without a hint to another page behind it. [options]: it has some, so only a hint in brackets is no part of it. */
    fun bare(question: String, number: Int?, options: Boolean = false): String {
        val q = withoutNumber(question, number)
        for (w in Regex("\\S+").findAll(q).toList().takeLast(9)) {
            if (w.range.first == 0 || !HINT.containsMatchIn(BanglaText.tidy(w.value))) continue
            val tail = q.substring(w.range.first); val before = q.substring(0, w.range.first)
            // In the middle of a sentence "page 12" may belong to the question.
            val apart = tail[0] in "[(" || !options && ('\n' in before.takeLast(1) || before.trimEnd().last() in "।?!.:;" || !PAGE.containsMatchIn(BanglaText.tidy(w.value)))
            if (apart && tail.any { it.isDigit() } && elsewhere(tail)) return before.trimEnd(' ', '\n', '(', '[', '-', '–', '—').trim()
        }
        return q
    }

    /** Removes a label such as "ক)" or "(খ)" from the start of an option. */
    fun withoutLabel(option: String): String =
        option.trim().replace(Regex("^(?:\\(\\s*[$LETTERS]\\s*\\)|[$LETTERS]\\s*[).।]|\\(\\s*[a-eA-E]\\s*\\)|[a-eA-E]\\))\\s*(?=\\S)"), "")

    internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    internal fun JsonElement?.int(): Int? = text()?.let { BanglaText.asciiDigits(it).trim().toDoubleOrNull()?.toInt() }
    internal fun JsonElement?.yes(): Boolean = text()?.equals("true", true) == true
}
