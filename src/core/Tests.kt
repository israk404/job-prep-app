package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*
import kotlin.math.pow
import kotlin.random.Random

/** The short daily test and full model tests. An open test survives closing the app. */
class Tests(private val store: Store, private val study: Study, private val random: Random = Random.Default) {
    private val db = store.db

    companion object {
        const val PAPER = "written"

        /** Splits [count] by the weights, never giving a subject more than it has. */
        fun split(count: Int, weights: Map<String, Double>, have: Map<String, Int>): Map<String, Int> {
            val out = LinkedHashMap<String, Int>()
            weights.keys.forEach { out[it] = 0 }
            repeat(minOf(count, weights.keys.sumOf { have[it] ?: 0 })) {
                val s = weights.keys.filter { out.getValue(it) < (have[it] ?: 0) && weights.getValue(it) > 0 }.minByOrNull { (out.getValue(it) + 0.5) / weights.getValue(it) } ?: return out
                out[s] = out.getValue(s) + 1
            }
            return out
        }
    }

    private fun open(kind: String, title: String, minutes: Int?, negative: Double, questions: List<Question>): Long = db.together {
        if (questions.isEmpty()) throw Refused("There are no approved questions for this test yet.")
        db.run("DELETE FROM test_item WHERE test_id IN (SELECT id FROM test WHERE finished IS NULL AND kind = ?)", kind)
        db.run("DELETE FROM test WHERE finished IS NULL AND kind = ?", kind)
        val id = db.insert("INSERT INTO test(kind, title, created, day, minutes, negative) VALUES(?,?,?,?,?,?)", kind, title, store.now().toEpochMilli(), study.today(), minutes, negative)
        questions.forEachIndexed { i, q -> db.run("INSERT INTO test_item(test_id, position, question_id, options) VALUES(?,?,?,?)", id, i, q.id, if (q.kind == Kind.WRITTEN) "" else Shuffle.order(q.options, q.explanation, random).joinToString(",")) }
        id
    }

    /** Half from the last days, then older ones, then the weakest. Nothing that was already answered today. */
    fun daily(): Long {
        val t = study.today()
        db.one("SELECT id FROM test WHERE kind = 'daily' AND day = $t AND finished IS NULL") { it.long(0) }?.let { return it }
        val n = study.goals().test
        class C(val id: Long, val first: Long, val weak: Double, val today: Boolean)
        val pool = db.query("SELECT c.question_id, c.first, c.stability, c.lapses, c.last FROM card c JOIN question q ON q.id = c.question_id WHERE c.hold = 0 AND c.first < $t AND ${Study.USABLE}") { C(it.long(0), it.long(1), it.int(3) * 10 - it.real(2), it.long(4) >= t) }.shuffled(random)
        val rested = pool.filter { !it.today }.ifEmpty { pool }
        val pick = LinkedHashSet<Long>()
        rested.filter { it.first >= t - 2 }.take((n + 1) / 2).forEach { pick += it.id }
        rested.sortedByDescending { it.weak }.take(maxOf(1, n / 5) + pick.size).forEach { if (pick.size < (n + 1) / 2 + n / 5) pick += it.id }
        rested.forEach { if (pick.size < n) pick += it.id }
        pool.forEach { if (pick.size < n) pick += it.id }
        return open("daily", "Daily test", null, 0.0, pick.shuffled(random).mapNotNull(store::question))
    }

    /** from: all, unseen, weak or an exam's number. subjects: a list of codes, or none for the balance of [Mix]: mine, bcs, bank or primary. made: true takes questions that an AI wrote as well. */
    fun model(a: JsonObject): Long {
        val count = (a["count"].int() ?: 50).coerceIn(5, 200)
        val from = a["from"].text() ?: "all"
        val exam = from.toLongOrNull()
        val t = study.today()
        if (exam != null) {
            val list = store.questions("WHERE ${Study.USABLE} AND q.id IN (SELECT question_id FROM seen WHERE exam_id = $exam) ORDER BY (SELECT MIN(number) FROM seen s WHERE s.question_id = q.id AND s.exam_id = $exam)")
            return open("model", nameOf(exam) ?: "Past paper", a["minutes"].int(), a["negative"].text()?.toDoubleOrNull() ?: 0.0, list)
        }
        class C(val id: Long, val subject: String, val rank: Double)
        val extra = (if (a["made"].yes()) "" else "AND q.made = 0 ") + when (from) { "unseen" -> "AND c.question_id IS NULL"; "weak" -> "AND (c.lapses > 0 OR c.stability < 3)"; else -> "" }
        // Random, but questions not met lately, missed before or asked in several exams have better chances.
        val all = db.query("SELECT q.id, COALESCE(q.subject, 'other'), c.question_id IS NULL, COALESCE(c.lapses, 0), COALESCE(c.last, 0), (SELECT COUNT(DISTINCT s.exam_id) FROM seen s WHERE s.question_id = q.id) FROM question q LEFT JOIN card c ON c.question_id = q.id WHERE ${Study.USABLE} AND COALESCE(c.hold, 0) = 0 $extra") {
            val weight = (if (it.int(2) == 1) 1.5 else 1.0) * (if (it.int(3) > 0) 1.5 else 1.0) * (if (it.int(5) > 1) 1.5 else 1.0) * (if (it.long(4) > t - 3) 0.2 else 1.0)
            C(it.long(0), it.text(1)!!, random.nextDouble().pow(1 / weight))
        }.groupBy { it.subject }
        val chosen = (a["subjects"] as? JsonArray)?.mapNotNull { it.text() }.orEmpty()
        val balance = study.mix.weights(a["pattern"].text() ?: "mine")
        val weights = if (chosen.isEmpty()) balance + all.keys.filter { it !in balance }.associateWith { 0.0 } else chosen.associateWith { maxOf(balance[it] ?: 0.0, 5.0) }
        var parts = split(count, weights, all.mapValues { it.value.size })
        val short = count - parts.values.sum()
        // Subjects outside the balance only fill what the others cannot.
        if (short > 0 && chosen.isEmpty()) all.keys.filter { weights.getValue(it) <= 0.0 }.let { rest -> parts = parts + split(short, rest.associateWith { 1.0 }, all.mapValues { it.value.size }) }
        val ids = parts.flatMap { (s, n) -> all[s].orEmpty().sortedByDescending { it.rank }.take(n).map { it.id } }
        return open("model", "Model test", a["minutes"].int(), a["negative"].text()?.toDoubleOrNull() ?: 0.0, ids.mapNotNull(store::question))
    }

    /** An exam's name with its year, so that papers of different years can be told apart. */
    private fun nameOf(exam: Long): String? = store.exams().firstOrNull { it.id == exam }?.heading?.takeIf { it.name.isNotEmpty() }?.let { h -> listOfNotNull(h.name, h.year?.toString()?.takeIf { it !in BanglaText.asciiDigits(h.name) }).joinToString(", ") }

    // ---- written papers ----

    /** from: an exam's number, or mixed with so many questions of each form. The person writes on paper and ticks the points afterwards. */
    fun paper(a: JsonObject): Long {
        val exam = a["from"].text()?.toLongOrNull()
        val list = if (exam != null) store.questions("WHERE ${Written.WHERE} AND q.id IN (SELECT question_id FROM seen WHERE exam_id = $exam) ORDER BY (SELECT MIN(number) FROM seen s WHERE s.question_id = q.id AND s.exam_id = $exam), q.id")
        else (a["forms"] as? JsonObject).let { f -> Written.FORMS.flatMap { form -> study.written(form, f?.get(form).int() ?: 0, again = true) } }.mapNotNull(store::question)
        if (list.isEmpty()) throw Refused("Choose at least one question.")
        val title = exam?.let(::nameOf) ?: "Written paper"
        return open(PAPER, title, a["minutes"].int() ?: list.sumOf(Written::minutes), 0.0, list)
    }

    /** The marks the person gave with the ticked points, all marks, and how many questions were marked. */
    fun paperScore(id: Long): Triple<Double, Int, Int> = items(id).let { all -> Triple(all.sumOf { Written.marks(it.shown.question) * (it.chosen ?: 0) / 100.0 }, all.sumOf { Written.marks(it.shown.question) }, all.count { it.chosen != null }) }

    /** [chosen] is the option, or for a written question how many percent of its points were there. */
    class Item(val position: Int, val shown: Shown, val chosen: Int?, val flag: Boolean)

    fun items(id: Long): List<Item> = db.query("SELECT position, question_id, options, chosen, flag FROM test_item WHERE test_id = $id ORDER BY position") { r -> listOf(r.long(0), r.long(1), r.text(2)!!, r.intOrNull(3), r.int(4)) }.mapNotNull { r ->
        store.question(r[1] as Long)?.let { q -> Item((r[0] as Long).toInt(), Shown(q, (r[2] as String).split(",").mapNotNull { it.toIntOrNull() }.takeIf { it.size == q.options.size } ?: q.options.indices.toList()), r[3] as Int?, r[4] == 1) }
    }

    fun mark(id: Long, position: Int, chosen: Int?, flag: Boolean) = db.run("UPDATE test_item SET chosen = ?, flag = ? WHERE test_id = ? AND position = ? AND EXISTS (SELECT 1 FROM test WHERE id = ? AND finished IS NULL)", chosen, if (flag) 1 else 0, id, position, id)

    /** Closes the test. Mistakes go back into learning by themselves, and so do right answers the person was not sure of. */
    fun finish(id: Long) {
        if (db.count("SELECT COUNT(*) FROM test WHERE id = $id AND finished IS NULL") == 0) return
        val kind = db.one("SELECT kind FROM test WHERE id = $id") { it.text(0) }
        db.together {
            for (i in items(id)) if (i.chosen != null) study.answer(i.shown.question.id, i.chosen, if (i.flag) "guess" else null, 0, when (kind) { "daily" -> "test"; PAPER -> "session"; else -> "model" })
            db.run("UPDATE test SET finished = ? WHERE id = ?", store.now().toEpochMilli(), id)
        }
        study.markDay()
    }

    fun drop(id: Long) = db.together { db.run("DELETE FROM test_item WHERE test_id = ?", id); db.run("DELETE FROM test WHERE id = ?", id) }

    fun openOne(kind: String): Long? = db.one("SELECT id FROM test WHERE kind = ? AND finished IS NULL ORDER BY id DESC LIMIT 1", kind) { it.long(0) }

    /** [luck]: how many of the answers the person was not sure of were right and wrong. */
    class Score(val right: Int, val wrong: Int, val skipped: Int, val marks: Double, val bySubject: List<Triple<String, Int, Int>>, val luck: Pair<Int, Int>)

    /** The same over all finished tests. */
    fun luck(): Pair<Int, Int> = db.one("SELECT COALESCE(SUM(i.chosen = q.answer), 0), COALESCE(SUM(i.chosen <> q.answer), 0) FROM test_item i JOIN test t ON t.id = i.test_id JOIN question q ON q.id = i.question_id WHERE i.flag = 1 AND i.chosen IS NOT NULL AND q.answer IS NOT NULL AND t.finished IS NOT NULL") { it.int(0) to it.int(1) } ?: (0 to 0)

    fun score(id: Long): Score {
        val negative = db.one("SELECT negative FROM test WHERE id = $id") { it.real(0) } ?: 0.0
        val all = items(id)
        fun ok(i: Item) = i.chosen != null && i.chosen == i.shown.question.answer
        val right = all.count(::ok); val skipped = all.count { it.chosen == null }; val wrong = all.size - right - skipped
        return Score(right, wrong, skipped, right - wrong * negative, all.groupBy { it.shown.question.subject ?: "other" }.map { (s, l) -> Triple(s, l.count(::ok), l.size) }.sortedByDescending { it.third }, all.filter { it.flag && it.chosen != null }.let { l -> l.count(::ok).let { it to l.size - it } })
    }
}
