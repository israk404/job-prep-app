package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*

enum class Status { VERIFIED, AI_ANSWER, NO_CORRECT_OPTION, INCOMPLETE, NEEDS_REVIEW }

/** One AI's own answer. [option] is null when it says no option is right. [changes]: the right answer can change as years pass. */
data class Solved(val option: Int?, val reason: String, val subject: String? = null, val topic: String? = null, val changes: Boolean? = null)

/** Where one AI files a question. */
data class Filed(val subject: String?, val topic: String?, val changes: Boolean?)

data class Decision(val status: Status, val answer: Int?, val note: String)

data class ToSolve(val id: Int, val question: String, val options: List<String>)

data class ExplanationCheck(val ok: Boolean, val problem: String?, val better: String?)

/** Compares the printed answer with answers the AIs worked out without seeing it. */
object Answers {
    fun isComplete(question: String, options: List<String>): Boolean =
        BanglaText.letterCount(question) >= 2 && options.size in 2..Reading.LETTERS.length && options.none { it.isBlank() }

    /** A closer look is needed only when somebody disagrees. [b] is the better one of the two: when it confirms what is printed, that is enough. */
    fun needsStronger(printed: PrintedKey, a: Solved?, b: Solved?): Boolean {
        val votes = listOfNotNull(a, b).map { it.option }.distinct()
        return when (printed) {
            is PrintedKey.Option -> votes.any { it != printed.index } && (b == null || b.option != printed.index)
            PrintedKey.NoCorrectOption -> votes.any { it != null }
            PrintedKey.Missing -> votes.size > 1 || votes == listOf(null)
        }
    }

    /** [made]: the first answer comes from the AI that wrote the question, not from a printed source. */
    fun decide(printed: PrintedKey, a: Solved?, b: Solved?, stronger: Solved?, made: Boolean = false): Decision {
        val votes = listOfNotNull(a, b, stronger)
        fun letter(i: Int?) = if (i == null) "no option" else Reading.LETTERS[i].toString()
        if (votes.isEmpty()) return Decision(Status.NEEDS_REVIEW, (printed as? PrintedKey.Option)?.index, "Not checked by an AI yet.")
        when (printed) {
            is PrintedKey.Option -> {
                val p = printed.index
                val against = votes.filter { it.option != p }
                if (against.isEmpty()) return Decision(Status.VERIFIED, p, if (made) "All checks agree." else "Printed answer confirmed.")
                val best = stronger ?: b
                if (best?.option == p) return Decision(Status.VERIFIED, p, (if (against.size == 1) "One AI said ${letter(against[0].option)}." else "Two AIs said something else.") + " A closer check confirmed " + if (made) "this answer." else "the printed answer.")
                val other = against.map { it.option }.distinct().joinToString(" or ") { letter(it) }
                return Decision(Status.NEEDS_REVIEW, p, (if (made) "The AI that made this question says" else "The source says") + " ${letter(p)}, but the AI check says $other.")
            }
            PrintedKey.NoCorrectOption -> {
                val same = votes.map { it.option }.distinct()
                return if (votes.size >= 2 && same.size == 1 && same[0] != null)
                    Decision(Status.NEEDS_REVIEW, null, "The source says no option is right, but the AI check says ${letter(same[0])}.")
                else Decision(Status.NO_CORRECT_OPTION, null, "The source says no option is right.")
            }
            PrintedKey.Missing -> {
                if (stronger != null) {
                    val support = votes.count { it.option == stronger.option }
                    if (stronger.option != null && support >= 2) return Decision(Status.AI_ANSWER, stronger.option, "No printed answer. $support of ${votes.size} AI checks agree.")
                    if (stronger.option == null && support >= 2) return Decision(Status.NO_CORRECT_OPTION, null, "No printed answer, and the AI checks found no right option.")
                    return Decision(Status.NEEDS_REVIEW, stronger.option, "No printed answer, and the AI checks disagree.")
                }
                val same = votes.map { it.option }.distinct()
                if (votes.size >= 2 && same.size == 1 && same[0] != null) return Decision(Status.AI_ANSWER, same[0], "No printed answer. Two AI checks agree.")
                return Decision(Status.NEEDS_REVIEW, same.singleOrNull(), "No printed answer, and not enough agreement.")
            }
        }
    }

    internal const val CHANGES = "\"v\" is true when the right answer can become wrong as years pass, such as who holds an office, the latest record, rank, price, population, budget or number of members. Otherwise it is false.\n"

    fun solvePrompt(items: List<ToSolve>): String = buildString {
        append("Answer these multiple-choice questions from Bangladeshi job exams. Work each one out yourself; calculate carefully where needed.\n")
        append("For each question write \"why\" first: the fact, rule or calculation that decides it, in one or two short sentences in the language of the question. Compare every option with it. Only then write \"a\", the letter of the option that follows from it. If no option is right, use \"none\".\n")
        append(CUSTOM)
        append(CHANGES).append(Subjects.RULES).append(Subjects.forPrompt)
        append("Return only JSON: {\"answers\":[{\"id\":1,\"why\":\"\",\"a\":\"ক\",\"s\":\"math\",\"t\":2,\"v\":false}]}\n\n")
        for (q in items) { put(q); append('\n') }
    }
    private const val CUSTOM = "Judge spelling questions letter by letter. Where books differ, answer as the Bangla Academy, Bangladeshi school books and the official answer keys do.\n"
    private fun StringBuilder.put(q: ToSolve) {
        append(q.id).append(". ").append(q.question).append('\n')
        q.options.forEachIndexed { i, o -> append(Reading.LETTERS[i]).append(") ").append(o).append('\n') }
    }

    /** Asks about questions that got different answers. It names them all, but not where each comes from. */
    fun closerPrompt(items: List<Pair<ToSolve, List<Int?>>>): String = buildString {
        append("These multiple-choice questions from Bangladeshi job exams got more than one answer from different people, so at least one of them is wrong. Find out what is right.\n")
        append("Take your time. For each question write \"why\" first: what decides it, and why the other answer that was given is wrong, in two or three short sentences in the language of the question. Only then write \"a\", the letter of the right option. It may also be an option nobody has given, or \"none\" if no option is right.\n")
        append(CUSTOM)
        append("Return only JSON: {\"answers\":[{\"id\":1,\"why\":\"\",\"a\":\"ক\"}]}\n\n")
        for ((q, given) in items) {
            put(q)
            append("Answers given: ").append(given.distinct().sortedBy { it ?: 99 }.joinToString(", ") { if (it == null) "none of them" else Reading.LETTERS[it].toString() }).append("\n\n")
        }
    }

    /** Replies that name an impossible option are left out, so they count as "not answered". */
    fun parseSolved(reply: String, items: List<ToSolve>): Map<Int, Solved> {
        val sizes = items.associate { it.id to it.options.size }
        val list = Reading.jsonIn(reply)?.get("answers") as? JsonArray ?: return emptyMap()
        return list.mapNotNull { it as? JsonObject }.mapNotNull { r ->
            val id = r["id"].int() ?: return@mapNotNull null
            val size = sizes[id] ?: return@mapNotNull null
            val a = r["a"].text()?.trim().orEmpty()
            val why = r["why"].text()?.trim().orEmpty()
            val f = filed(r)
            if (a.equals("none", true)) return@mapNotNull id to Solved(null, why, f.subject, f.topic, f.changes)
            val k = Reading.key(a) as? PrintedKey.Option ?: return@mapNotNull null
            if (k.index < size) id to Solved(k.index, why, f.subject, f.topic, f.changes) else null
        }.toMap()
    }

    internal fun filed(r: JsonObject): Filed {
        val subject = Subjects.find(r["s"].text())
        return Filed(subject?.code, subject?.topics?.getOrNull((r["t"].int() ?: 0) - 1), r["v"].text()?.let { it.equals("true", true) })
    }

    /** Asks only for the subject and whether the answer can change, for questions that have an answer already. */
    fun filePrompt(items: List<ToSolve>): String = buildString {
        append("File these questions from Bangladeshi job exams. Do not solve them.\n")
        append(CHANGES).append(Subjects.RULES).append(Subjects.forPrompt)
        append("Return only JSON: {\"files\":[{\"id\":1,\"s\":\"math\",\"t\":2,\"v\":false}]}\n\n")
        for (q in items) append(q.id).append(". ").append(q.question.take(300)).append(" [").append(q.options.joinToString(" / ").take(160)).append("]\n")
    }

    fun parseFiles(reply: String): Map<Int, Filed> = (Reading.jsonIn(reply)?.get("files") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r -> r["id"].int()?.let { it to filed(r) } }.toMap()

    /** Asks only for the topic of questions whose subject is settled. */
    fun topicPrompt(subject: Subject, items: List<ToSolve>): String = buildString {
        append("These questions from Bangladeshi job exams belong to the subject ").append(subject.name).append(". File each one under the topic it tests. Do not solve them.\n\"t\" is the number of the topic from this list. Use 0 only when none fits.\n")
        subject.topics.forEachIndexed { i, t -> append(i + 1).append(' ').append(t).append('\n') }
        append("Return only JSON: {\"files\":[{\"id\":1,\"t\":2}]}\n\n")
        for (q in items) append(q.id).append(". ").append(q.question.take(300)).append(" [").append(q.options.joinToString(" / ").take(160)).append("]\n")
    }

    fun parseTopics(subject: Subject, reply: String): Map<Int, String> = (Reading.jsonIn(reply)?.get("files") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r -> r["id"].int()?.let { id -> subject.topics.getOrNull((r["t"].int() ?: 0) - 1)?.let { id to it } } }.toMap()

    fun explanationPrompt(items: List<Triple<ToSolve, Int, String>>): String = buildString {
        append("Each item has a question, its correct answer and a printed explanation. Check the explanation.\n")
        append("\"ok\" is false if it names a different answer, contains a wrong fact or a wrong calculation. Then say what is wrong in \"problem\" and give a corrected explanation of at most 50 words in \"better\", in the same language. Otherwise both are null.\n")
        append("Return only JSON: {\"checks\":[{\"id\":1,\"ok\":true,\"problem\":null,\"better\":null}]}\n\n")
        for ((q, answer, text) in items) {
            append(q.id).append(". ").append(q.question).append('\n')
            q.options.forEachIndexed { i, o -> append(Reading.LETTERS[i]).append(") ").append(o).append('\n') }
            append("Correct answer: ").append(Reading.LETTERS[answer]).append(") ").append(q.options[answer]).append('\n')
            append("Explanation: ").append(text).append("\n\n")
        }
    }

    fun parseExplanations(reply: String): Map<Int, ExplanationCheck> =
        (Reading.jsonIn(reply)?.get("checks") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r ->
            val id = r["id"].int() ?: return@mapNotNull null
            if (r["ok"].text() == null) return@mapNotNull null
            id to ExplanationCheck(r["ok"].yes(), r["problem"].text()?.ifBlank { null }, r["better"].text()?.ifBlank { null })
        }.toMap()

    /** A longer, simpler explanation for someone who did not understand the short one. [steps]: for calculations and puzzles, one step after the other. */
    fun morePrompt(q: ToSolve, answer: Int, known: String?, steps: Boolean = false): String = buildString {
        if (steps) {
            append("A student preparing for Bangladesh government job exams wants to see how this is solved. Show it step by step, in the language of the question.\n")
            append("One step on each line, beginning with its number. Each step says in a few simple words what is done and why, and then shows the calculation with its result. Leave out no step a beginner needs. ")
            append("Then an empty line and one last line that begins with \"সহজ উপায়:\" (in an English question \"Quick way:\") with the fastest way in the exam hall. Leave this line out if there is no faster way. At most 140 words. Plain text, no headings, no markdown. Write fractions as 2/3 and powers as x².\n")
            append("Calculate carefully. If you do not reach the right answer below, say so in one sentence instead.\n\n")
        } else {
            append("A student preparing for Bangladesh government job exams got this question wrong or does not understand it. Explain it simply, in the language of the question.\n")
            append("Give: why the answer is right, why the most tempting wrong option is wrong, and one short trick to remember it. At most 110 words. Plain text, no headings, no markdown.\n")
            append("If you are not sure of a fact, leave it out.\n\n")
        }
        append(q.question).append('\n')
        q.options.forEachIndexed { i, o -> append(Reading.LETTERS[i]).append(") ").append(o).append('\n') }
        append("Right answer: ").append(Reading.LETTERS[answer]).append(") ").append(q.options[answer]).append('\n')
        if (known != null) append("Known explanation: ").append(known).append('\n')
    }
}
