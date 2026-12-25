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

    fun prompt(items: List<Question>): String = buildString {
        append("These are questions of written exams for government jobs in Bangladesh, such as BCS and bank. Write for each one the answer that gets full marks. It is in the language in which the exam wants it; a translation is in the other language.\n")
        append("\"p\" lists the points an examiner looks for, and \"x\" is the model answer. How long they are depends on the form that is named with each question:\n")
        append("short: \"x\" is the exact answer in one to three sentences, \"p\" its one to four facts.\n")
        append("sum: \"x\" is the solution, one step on each line with its calculation and its result, and the last line the final answer with its unit. \"p\" holds the formula or idea that is needed and the final answer. Calculate carefully.\n")
        append("translate: \"x\" is the complete translation, correct and natural. \"p\" lists up to six words or phrases that are hard here, each as: word = translation.\n")
        append("long: \"p\" lists six to ten points in the order in which they are written, each a short sentence with its fact, name, year or number. \"x\" is a model text of at most 220 words: a strong beginning, the main points joined well, a short end. A letter, application or report has its proper form.\n")
        append("Use only facts you are sure of, and leave out a number you are not sure of. Write fractions as 2/3 and powers as x². No headings with signs, no markdown. If a question cannot be answered because a part of it is missing, leave it out.\n")
        append("Return only JSON: {\"answers\":[{\"id\":1,\"p\":[\"\",\"\"],\"x\":\"\"}]}\n\n")
        items.forEachIndexed { i, q -> append(i + 1).append(". [").append(form(q)); q.marks?.let { append(", ").append(it).append(" marks") }; append("] ").append(q.text).append("\n\n") }
    }

    class Answer(val points: List<String>, val text: String)

    fun parse(reply: String): Map<Int, Answer> = (Reading.jsonIn(reply)?.get("answers") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r ->
        val id = r["id"].int() ?: return@mapNotNull null
        val text = (r["x"].let { if (it is JsonArray) it.mapNotNull { l -> l.text() }.joinToString("\n") else it.text() })?.trim()?.ifEmpty { null } ?: return@mapNotNull null
        id to Answer((r["p"] as? JsonArray).orEmpty().mapNotNull { it.text()?.trim()?.ifEmpty { null } }, text)
    }.toMap()
}
