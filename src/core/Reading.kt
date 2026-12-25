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

data class ReadQuestion(
    val number: Int?, val question: String, val options: List<String>, val key: PrintedKey,
    val explanation: String?, val needsPicture: Boolean, val written: Boolean
)

data class ReadPage(val heading: ExamHeading?, val questions: List<ReadQuestion>)

/** The instructions sent with a page, and how the reply is understood. */
object Reading {
    const val LETTERS = "কখগঘঙচছজ"

    private const val FROM_IMAGES = "These images are pieces of one page from a Bangladeshi job-exam source, in reading order: left column first. Neighbouring pieces overlap a little, so ignore cut-off words at an edge and never list a question twice.\n"
    private const val FROM_TEXT = "These images show neighbouring pages of a Bangladeshi job-exam PDF, and their exact text is given at the end. Take every letter from the text, and use the images to see which options belong to which question and in what order. Options without letters go left to right, then down.\n"

    private val rules = """
Copy every question exactly as printed. Do not correct spelling, do not translate, do not solve, and never fill in anything that is missing.
A narrow strip or a separate list may pair question numbers with the correct option letter, or with the word Note. Use it for "key". Use "Note" too when the source says the question was cancelled or has no correct option. If no answer is printed, "key" is null.
If a question number is hidden, work it out from the order.
Write fractions as 2/3 and powers as x². Keep Bangla digits as Bangla digits.
"x" is the printed explanation. Copy it if it is 60 words or fewer; if it is longer, give its key facts in at most 50 words, using only what is printed. Use null if there is none.
"pic" is true only if the question cannot be answered without a drawing, chart or picture.
"written" is true for a written-exam question that has no options.
"exam" is the exam these questions come from, if the page shows its heading, otherwise null. "name" is the exam or office, such as "৪৪তম বিসিএস প্রিলিমিনারি" or "খাদ্য অধিদপ্তর". "post" is the job, such as "উপ-খাদ্য পরিদর্শক", or null. "year" is the year of the exam. Never give the name of a book, publisher, coaching centre or website.
Return only JSON:
{"exam":{"name":"","post":null,"year":2024},"questions":[{"n":12,"q":"","o":["","","",""],"key":"ক","x":null,"pic":false,"written":false}]}
""".trim()

    val prompt = FROM_IMAGES + rules

    /** For PDF pages whose own text can be trusted, so no picture is sent. */
    fun textPrompt(pages: List<String>, next: String?): String = FROM_TEXT + rules +
        "\n\n" + pages.joinToString("\n\n") { "=== PAGE ===\n$it" } +
        (next?.let { "\n\n=== START OF THE NEXT PAGE, only to finish the last question; list nothing that begins here ===\n$it" } ?: "")

    /** Asks another AI to copy only the doubtful questions again, without showing it the first reading in full. */
    fun againPrompt(items: List<Pair<Int, ReadQuestion>>): String = """
These images are pieces of one page from a Bangladeshi job-exam source.
Copy only the questions listed below, letter by letter, exactly as printed. Look closely at similar letters and joined letters. Do not correct spelling, even if a word looks wrong. Do not solve.
Return only JSON: {"questions":[{"n":1,"q":"","o":["","","",""]}]}
Use the number before the colon as "n". What follows it only shows which question is meant:
""".trim() + "\n" + items.joinToString("\n") { (n, q) -> "$n: " + (q.number?.let { "the question with printed number $it" } ?: (q.question.split(Regex("\\s+")).take(3).joinToString(" ") + "…")) }

    /** Asks for a fresh reading of single questions, each cut out as its own picture. */
    fun cropPrompt(count: Int): String = """
Each of these $count images shows one question from a Bangladeshi job exam. The first image is number 1, the next is number 2, and so on. A cut-off neighbour may be visible at the top or bottom edge; ignore it.
Copy each question letter by letter, exactly as printed. Look closely at similar letters and joined letters. Do not correct spelling, do not solve, and never fill in anything that is missing.
Write fractions as 2/3 and powers as x². "x" is the printed explanation if one is visible, otherwise null.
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
        val list = root["questions"] as? JsonArray ?: return null
        val questions = list.mapNotNull { it as? JsonObject }.map { q ->
            val options = (q["o"] as? JsonArray).orEmpty().map { withoutLabel(it.text().orEmpty()) }
            ReadQuestion(
                number = q["n"].int(), question = q["q"].text().orEmpty().trim(), options = options,
                key = key(q["key"].text()), explanation = q["x"].text()?.trim()?.ifEmpty { null },
                needsPicture = q["pic"].yes(), written = q["written"].yes() && options.isEmpty()
            )
        }
        return ReadPage((root["exam"] as? JsonObject)?.let(::heading), questions)
    }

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

    /** Removes a label such as "ক)" or "(খ)" from the start of an option. */
    fun withoutLabel(option: String): String =
        option.trim().replace(Regex("^(?:\\(\\s*[$LETTERS]\\s*\\)|[$LETTERS]\\s*[).।]|\\(\\s*[a-eA-E]\\s*\\)|[a-eA-E]\\))\\s*(?=\\S)"), "")

    internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    internal fun JsonElement?.int(): Int? = text()?.let { BanglaText.asciiDigits(it).trim().toDoubleOrNull()?.toInt() }
    internal fun JsonElement?.yes(): Boolean = text()?.equals("true", true) == true
}
