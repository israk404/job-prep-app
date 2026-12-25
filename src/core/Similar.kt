package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*

/** "Same type, new numbers": an AI makes a few new questions that are solved in the same way as one the person knows. */
class Similar(private val store: Store, private val ai: Ai) {
    /** [sum]: the whole calculation in one line, which the app can check itself. */
    class Fresh(val text: String, val options: List<String>, val answer: Int, val steps: String, val sum: String?)

    companion object {
        const val COUNT = 3
        /** Only here new numbers make sense. */
        val SUBJECTS = setOf("math", "mental")
        fun fits(q: Question) = q.kind == Kind.MCQ && q.answer != null && !q.picture && q.subject in SUBJECTS

        fun prompt(q: Question, count: Int = COUNT): String = buildString {
            append("A student preparing for job exams in Bangladesh wants to practise this type of question again. Make ").append(count).append(" new questions of exactly the same type. Each is solved in the same way as the original, but has other numbers, and other names or things where it has any. The first is as hard as the original, the last a little harder.\n")
            append("- Same language, same style and length, ").append(q.options.size).append(" options.\n")
            append("- Choose the numbers so that the result comes out clean, as in an exam. Work each question out completely before you write it down.\n")
            append("- Exactly one option is right. The wrong ones are what typical mistakes lead to, and no two options are equal. Change the place of the right answer from question to question.\n")
            append("- \"steps\" is the solution in 2 to 5 short lines, each with its calculation and its result, in the language of the question.\n")
            append("- \"sum\" is the whole calculation of the right answer as one expression, only with the digits 0-9 and + - * / ^ ( ) sqrt(), such as \"1200*5*3/100\". It must give the number of the right option. It is null when the answer is not one number.\n")
            append("- Write fractions as 2/3 and powers as x². If the original has Bangla digits, use Bangla digits everywhere except in \"sum\".\n")
            append("If the original cannot be repeated with other numbers, or needs a drawing, return an empty list.\n")
            append("Return only JSON: {\"items\":[{\"q\":\"\",\"o\":[\"\",\"\",\"\",\"\"],\"a\":\"ক\",\"steps\":[\"\",\"\"],\"sum\":\"1200*5*3/100\"}]}\n\nTHE ORIGINAL\n")
            append(q.text).append('\n')
            q.options.forEachIndexed { i, o -> append(Reading.LETTERS[i]).append(") ").append(o).append('\n') }
            append("Right answer: ").append(Reading.LETTERS[q.answer!!]).append(") ").append(q.options[q.answer]).append('\n')
            (q.more ?: q.explanation)?.let { append("How it is solved: ").append(it.take(800)).append('\n') }
        }

        fun parse(reply: String): List<Fresh> = (Reading.jsonIn(reply)?.get("items") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r ->
            val text = r["q"].text()?.trim().orEmpty(); val options = (r["o"] as? JsonArray).orEmpty().map { Reading.withoutLabel(it.text().orEmpty()) }
            val answer = (Reading.key(r["a"].text()) as? PrintedKey.Option)?.index
            val steps = when (val s = r["steps"]) { is JsonArray -> s.mapNotNull { it.text()?.trim()?.ifEmpty { null } }.joinToString("\n"); else -> s.text().orEmpty().trim() }
            if (!Answers.isComplete(text, options) || answer == null || answer >= options.size || Misread.identicalOptions(options)) null else Fresh(text, options, answer, steps, r["sum"].text()?.trim()?.ifEmpty { null })
        }
    }

    private fun solved(model: Model, list: List<Fresh>): Map<Int, Int?> {
        val items = list.mapIndexed { i, f -> ToSolve(i + 1, f.text, f.options) }
        return Answers.parseSolved(ai.ask(model, "practice", Answers.solvePrompt(items), single = true), items).mapValues { it.value.option }
    }

    /** Only questions whose answer holds: the calculation must not lead elsewhere, and an AI that does not know the answer must find the same one. */
    fun make(id: Long): List<Fresh> {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        if (!fits(q)) throw Refused("This works only for calculations and puzzles that have an answer and need no drawing.")
        val first = ai.model(Role.FIRST) ?: throw AiTrouble(Trouble.NO_KEY, "Add an AI key in Settings first.")
        val second = ai.model(Role.SECOND) ?: first; val strong = ai.model(Role.JUDGE)
        for ((maker, checker) in listOfNotNull(first to second, strong?.let { it to first }).distinct()) {
            val made = parse(ai.ask(maker, "practice", prompt(q), single = true)).map { it to Calc.proves(it.sum, it.options, it.answer) }.filter { it.second != false && it.first.text != q.text }
            if (made.isEmpty()) continue
            // Without a second opinion only those stay that the app has worked out itself.
            val said = try { solved(checker, made.map { it.first }) } catch (e: AiTrouble) { null }
            made.filterIndexed { i, (f, proof) -> if (said == null || i + 1 !in said) proof == true else said[i + 1] == f.answer }.map { it.first }.ifEmpty { null }?.let { return it }
        }
        throw Refused("The AI could not make a good question of this type. Try another one.")
    }

    /** The person keeps one: it joins the bank beside the question it came from. Returns its number, and whether it was there already. */
    fun keep(from: Long, f: Fresh): Pair<Long, Boolean> {
        val q = store.question(from) ?: throw Refused("This question no longer exists.")
        store.finder.find(f.text, f.options)?.takeIf { it.second == QuestionMatch.SAME }?.let { return it.first.id to true }
        return store.own(f.text, f.options, f.answer, f.steps.ifEmpty { null }, "Made by AI after a question in your bank, and checked. You kept it.", q.subject, q.topic) to false
    }
}
