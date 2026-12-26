package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*

/** Written questions: how they are answered, how long that takes, and the model answers an AI writes for them. */
object Written {
    const val SHORT = "short"; const val SUM = "sum"; const val TRANSLATE = "translate"; const val LONG = "long"
    val FORMS = listOf(SHORT, SUM, TRANSLATE, LONG)
    /** From this share of the points on, in percent, an answer counts as known. */
    const val GOOD = 60
    /** All written questions of the bank, with or without an answer. */
    const val WHERE = "q.review = 1 AND q.kind = 'written'"

    private val MARKS = mapOf(SHORT to 5, SUM to 5, TRANSLATE to 10, LONG to 15)
    private val MINUTES = mapOf(SHORT to 3, SUM to 6, TRANSLATE to 12, LONG to 25)
    fun form(q: Question) = q.form?.takeIf { it in FORMS } ?: SHORT
    /** The printed marks, or what such a question usually gives. */
    fun marks(q: Question): Int = q.marks ?: MARKS.getValue(form(q))
    /** Written exams give about 1.2 minutes for each mark. */
    fun minutes(q: Question): Int = q.marks?.let { maxOf(2, Math.round(it * 1.2f)) } ?: MINUTES.getValue(form(q))

    /** Known when most points were there. 1 is what the two buttons under a card send. */
    fun known(percent: Int?): Boolean = percent == 1 || (percent ?: 0) >= GOOD

    // ---- model answers ----

    /** So many questions go into one request that the answers do not become too long. */
    fun together(waiting: List<Question>): List<Question> {
        var room = 8
        return waiting.takeWhile { q -> room -= when (form(q)) { LONG -> 4; TRANSLATE -> 3; else -> 1 }; room >= 0 || q === waiting.first() }
    }

    /** [again]: the ids of those the person wants to have better than they are. */
    fun prompt(items: List<Question>, again: Set<Long> = emptySet()): String = buildString {
        append("These are questions of written exams for government jobs in Bangladesh, such as BCS and bank. The reader learns from your answers by heart and has no other book. Write for each question the answer that gets full marks and is still easy to learn: easy words, short sentences, the answer itself first, and nothing that does not bring marks. It is in the language in which the exam wants it, Bangla in its standard চলিত form; a translation is in the other language.\n")
        append("\"p\" lists the points an examiner looks for, the most important first. Each is short enough to remember and holds its name, year, number or term, so that whoever knows them can also answer an MCQ about it. \"x\" is the model answer. \"tip\" is one short line that makes it easy to remember, such as the first letters of the points, a link between two facts, or what it is mixed up with; null if nothing really helps. How long they are depends on the form that is named with each question:\n")
        append("short: \"x\" has at most 60 words, or at most 120 when the question gives 5 marks or more or asks for several things. \"p\" holds its two to five facts.\n")
        append("sum: \"x\" is the solution, one step on each line with its calculation and its result, and the last line the final answer with its unit. \"p\" holds the formula or idea that is needed and the final answer. Calculate carefully.\n")
        append("translate: \"x\" is the complete translation, correct and natural. \"p\" lists up to six words or phrases that are hard here, each as: word = translation.\n")
        append("long: \"p\" lists six to ten points in the order in which they are written, each a short sentence with its fact, name, year or number. \"x\" is a model text of at most 220 words: a strong beginning, the main points joined well, a short end. A letter, application or report has its proper form.\n")
        append("Use only facts you are sure of, and leave out a number you are not sure of. Write fractions as 2/3 and powers as x². No headings with signs, no markdown. If a question cannot be answered because a part of it is missing, leave it out.\n")
        val given = items.any { printed(it) != null }
        if (given) append("Under some questions stands the answer the source prints. Build on it: keep its facts where they are right, make it easier and shorter where it is long, and add what is missing for full marks. If it is only a hint such as “see page 334”, take no notice of it. \"wrong\" names in a few words what is wrong in it, otherwise it is null.\n")
        append("Return only JSON: {\"answers\":[{\"id\":1,\"p\":[\"\",\"\"],\"x\":\"\",\"tip\":null").append(if (given) ",\"wrong\":null" else "").append("}]}\n\n")
        items.forEachIndexed { i, q ->
            append(i + 1).append(". [").append(form(q)); q.marks?.let { append(", ").append(it).append(" marks") }; append("] ").append(q.text).append('\n')
            printed(q)?.let { append("Printed answer: ").append(it.take(3000)).append('\n') }
            if (q.id in again && q.explanation != null && q.source != "printed") append("The reader had this answer and wants a better one, easier to understand and to remember: ").append(q.explanation.take(3000)).append('\n')
            append('\n')
        }
    }

    /** What the source itself gives as the answer. Once an AI has written one, it is kept as the old one. */
    fun printed(q: Question): String? = if (q.source == "printed") q.explanation?.let { x -> (listOf(x) + q.options.filter { it !in x }).joinToString("\n") } else q.old

    /** [wrong]: what the AI does not believe in the printed answer. */
    class Answer(val points: List<String>, val text: String, val tip: String? = null, val wrong: String? = null)

    fun parse(reply: String): Map<Int, Answer> = (Reading.jsonIn(reply)?.get("answers") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r ->
        val id = r["id"].int() ?: return@mapNotNull null
        val text = (r["x"].let { if (it is JsonArray) it.mapNotNull { l -> l.text() }.joinToString("\n") else it.text() })?.trim()?.ifEmpty { null } ?: return@mapNotNull null
        id to Answer((r["p"] as? JsonArray).orEmpty().mapNotNull { it.text()?.trim()?.ifEmpty { null } }, text, Reading.some(r["tip"]), Reading.some(r["wrong"]))
    }.toMap()
}
