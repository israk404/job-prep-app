package com.israk.jobprep.core

import kotlinx.serialization.json.*
import java.time.Instant

data class Page(val id: Long, val batch: Long, val file: Long, val no: Int, val part: Int, val mode: String, val text: String, val whole: Boolean, val images: Int, val state: String, val next: String?)

data class Question(
    val id: Long, val kind: String, val text: String, val options: List<String>, val answer: Int?, val printed: PrintedKey, val status: Status,
    val note: String?, val explanation: String?, val source: String?, val old: String?, val subject: String?, val topic: String?,
    val picture: Boolean, val doubt: String?, val checked: Boolean, val similarTo: Long?, val pageId: Long?,
    val review: Int, val place: String?, val more: String?, val changes: Boolean?, val fresh: Long?, val mine: Boolean
)

data class Exam(val id: Long, val heading: ExamHeading, val named: Boolean)

/** Pictures of pages and PDFs in work, kept as ordinary files next to the databases. */
interface Files {
    fun write(name: String, bytes: ByteArray)
    fun read(name: String): ByteArray?
    fun delete(name: String)
    fun size(name: String): Long
    /** Adds to the end of a file, or starts it anew at 0. */
    fun append(name: String, at: Long, bytes: ByteArray)
}

fun picture(pageId: Long, index: Int) = "p${pageId}_$index.jpg"

/** A single question cut out for a second reading. */
fun crop(questionId: Long) = "q$questionId.jpg"

fun List<String>.packed(): String = buildJsonArray { forEach { add(it) } }.toString()
fun unpack(s: String?): List<String> = s?.let { runCatching { Json.parseToJsonElement(it).jsonArray.map { e -> e.jsonPrimitive.content } }.getOrNull() }.orEmpty()

fun PrintedKey.packed(): String? = when (this) { is PrintedKey.Option -> index.toString(); PrintedKey.NoCorrectOption -> "none"; PrintedKey.Missing -> null }
fun unpackKey(s: String?): PrintedKey = when { s == null -> PrintedKey.Missing; s == "none" -> PrintedKey.NoCorrectOption; else -> s.toIntOrNull()?.let { PrintedKey.Option(it) } ?: PrintedKey.Missing }

class Store(val db: Db, val now: () -> Instant) {
    private val time get() = now().toEpochMilli()
    @Volatile var finder: Finder = load()
        private set

    private fun load() = Finder().also { f -> db.query("SELECT id, text, options FROM question") { Stored(it.long(0), it.text(1)!!, unpack(it.text(2))) }.forEach(f::put) }

    /** Call after stored questions were replaced. */
    fun refresh() { finder = load(); lastId = 0 }

    private var lastId = 0L

    /** Question numbers come from the clock and are never used twice, not even after a restore, so progress can never land on another question. */
    @Synchronized fun freshId(): Long {
        if (lastId == 0L) lastId = db.one("SELECT MAX((SELECT COALESCE(MAX(id), 0) FROM question), (SELECT COALESCE(MAX(question_id), 0) FROM card), (SELECT COALESCE(MAX(question_id), 0) FROM answer))") { it.long(0) } ?: 0L
        lastId = maxOf(time * 1000, lastId + 1)
        return lastId
    }

    companion object {
        const val WAITING = 0
        const val APPROVED = 1
        const val REJECTED = 2
        private const val PAGE = "SELECT id, batch_id, file_id, no, part, mode, text, whole, images, state, next FROM page"
        private const val QUESTION = "SELECT q.id, q.kind, q.text, q.options, q.answer, q.printed, q.status, q.note, q.explanation, q.source, q.old_explanation, q.subject, q.topic, q.picture, q.doubt, q.checked, q.similar_to, q.page_id, q.review, q.place, q.more, q.changes, q.fresh, q.mine FROM question q"
        private fun page(r: Row) = Page(r.long(0), r.long(1), r.long(2), r.int(3), r.int(4), r.text(5)!!, r.text(6)!!, r.int(7) == 1, r.int(8), r.text(9)!!, r.text(10))
        private fun question(r: Row) = Question(
            r.long(0), r.text(1)!!, r.text(2)!!, unpack(r.text(3)), r.intOrNull(4), unpackKey(r.text(5)), Status.valueOf(r.text(6)!!), r.text(7), r.text(8), r.text(9), r.text(10),
            r.text(11), r.text(12), r.int(13) == 1, r.text(14), r.int(15) == 1, if (r.isNull(16)) null else r.long(16), if (r.isNull(17)) null else r.long(17), r.int(18), r.text(19), r.text(20),
            r.intOrNull(21)?.let { it == 1 }, if (r.isNull(22)) null else r.long(22), r.int(23) == 1
        )
    }

    fun setting(name: String): String? = db.one("SELECT value FROM setting WHERE name = ?", name) { it.text(0) }
    fun set(name: String, value: String?) = if (value == null) db.run("DELETE FROM setting WHERE name = ?", name) else db.run("INSERT OR REPLACE INTO setting(name, value) VALUES(?, ?)", name, value)

    fun pages(where: String, vararg args: Any?): List<Page> = db.query("$PAGE WHERE $where", *args, map = ::page)
    fun questions(where: String, vararg args: Any?): List<Question> = db.query("$QUESTION $where", *args, map = ::question)
    fun question(id: Long): Question? = questions("WHERE q.id = ?", id).firstOrNull()

    fun exams(): List<Exam> = db.query("SELECT id, name, post, year, named FROM exam ORDER BY id") {
        Exam(it.long(0), ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3)), it.int(4) == 1)
    }

    /** The stored exam with this heading, or a new one. */
    fun examFor(h: ExamHeading): Long = exams().firstOrNull { it.named && Exams.sameExam(it.heading, h) }?.also { if (it.heading.year == null && h.year != null) db.run("UPDATE exam SET year = ? WHERE id = ?", h.year, it.id) }?.id
        ?: db.insert("INSERT INTO exam(name, post, year, named, created) VALUES(?,?,?,1,?)", h.name, h.post, h.year, time)

    fun unnamedExam(): Long = db.insert("INSERT INTO exam(name, named, created) VALUES('', 0, ?)", time)

    /** Gives an unnamed exam its name. If that exam is already stored, the two become one. */
    fun nameExam(id: Long, h: ExamHeading) {
        val same = exams().firstOrNull { it.id != id && it.named && Exams.sameExam(it.heading, h) }
        db.together {
            if (same != null) {
                db.run("UPDATE seen SET exam_id = ? WHERE exam_id = ?", same.id, id)
                db.run("DELETE FROM exam WHERE id = ?", id)
            } else db.run("UPDATE exam SET name = ?, post = ?, year = ?, named = 1 WHERE id = ?", h.name, h.post, h.year, id)
        }
    }

    sealed interface Added { val id: Long; data class New(override val id: Long) : Added; data class Known(override val id: Long, val filled: Boolean) : Added }

    /** Adds a question unless the very same one is stored. A stored one only gets what it was missing. */
    fun add(q: ReadQuestion, page: Page, doubt: String?, unsure: String?): Added = db.together {
        val options = q.options
        val complete = q.written || Answers.isComplete(q.question, options)
        val twin = sameSpot(q, page) ?: finder.find(q.question, options)
        val match = twin?.second
        if (twin != null && (match == QuestionMatch.SAME)) {
            val old = question(twin.first.id)!!
            val betterText = old.status == Status.INCOMPLETE && complete
            val newKey = old.printed == PrintedKey.Missing && q.key != PrintedKey.Missing
            val newWhy = old.source != "printed" && old.source != "user" && q.explanation != null
            if (betterText) {
                db.run("UPDATE question SET text = ?, options = ?, status = ?, checked = 0 WHERE id = ?", q.question, options.packed(), Status.NEEDS_REVIEW.name, old.id)
                finder.put(Stored(old.id, q.question, options))
            }
            if (newKey) db.run("UPDATE question SET printed = ?, answer = ?, checked = 0 WHERE id = ?", q.key.packed(), (q.key as? PrintedKey.Option)?.index, old.id)
            if (newWhy) db.run("UPDATE question SET explanation = ?, source = 'printed', checked = 0 WHERE id = ?", q.explanation, old.id)
            if ((betterText || newKey || newWhy) && old.review == APPROVED) db.run("UPDATE question SET review = 0 WHERE id = ?", old.id)
            see(old.id, page.id, q.number)
            return@together Added.Known(old.id, betterText || newKey || newWhy)
        }
        val status = if (!complete) Status.INCOMPLETE else Status.NEEDS_REVIEW
        val note = if (!complete) "Part of this question is missing on the page." else if (unsure != null) "Two readings of this question differ. Check the wording." else null
        val id = freshId()
        db.run(
            "INSERT INTO question(id, kind, text, options, answer, printed, status, note, explanation, source, picture, doubt, checked, similar_to, page_id, created) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            id, if (q.written) "written" else "mcq", q.question, options.packed(), (q.key as? PrintedKey.Option)?.index?.takeIf { it < options.size }, q.key.packed(), status.name, note,
            q.explanation, q.explanation?.let { "printed" }, if (q.needsPicture) 1 else 0, unsure ?: doubt, if (complete && !q.written) 0 else 1,
            if (match == QuestionMatch.RELATED) twin.first.id else null, page.id, time
        )
        finder.put(Stored(id, q.question, options))
        see(id, page.id, q.number)
        Added.New(id)
    }

    /** The same number on a neighbouring page of the same file is the same question, cut by a page break. The pages may have been read on different days. */
    private fun sameSpot(q: ReadQuestion, page: Page): Pair<Stored, QuestionMatch>? {
        if (q.number == null) return null
        val near = db.query(
            "SELECT q.id, q.text, q.options FROM seen s JOIN question q ON q.id = s.question_id JOIN page p ON p.id = s.page_id WHERE p.file_id = ? AND s.number = ? AND p.no BETWEEN ${page.no - 1} AND ${page.no + 1}",
            page.file, q.number
        ) { Stored(it.long(0), it.text(1)!!, unpack(it.text(2))) }
        val g = BanglaText.grams(q.question, 3)
        return near.firstOrNull { Repeats.similarity(BanglaText.grams(it.text, 3), g) >= 0.8 }?.let { it to QuestionMatch.SAME }
    }

    private fun see(question: Long, page: Long, number: Int?) =
        db.run("INSERT OR IGNORE INTO seen(question_id, exam_id, page_id, number) VALUES(?, NULL, ?, ?)", question, page, number)

    fun delete(id: Long) = db.together {
        db.run("DELETE FROM seen WHERE question_id = ?", id)
        db.run("DELETE FROM vote WHERE question_id = ?", id)
        db.run("DELETE FROM card WHERE question_id = ?", id)
        db.run("DELETE FROM test_item WHERE question_id = ?", id)
        db.run("DELETE FROM question WHERE id = ?", id)
        db.run("UPDATE question SET similar_to = NULL WHERE similar_to = ?", id)
        finder.remove(id)
        db.run("DELETE FROM exam WHERE id NOT IN (SELECT exam_id FROM seen WHERE exam_id IS NOT NULL)")
    }

    /** Works out where the questions of a page stand on its pictures, once its lines are known. */
    fun locate(page: Long) {
        val lines = Place.unpackLines(db.one("SELECT lines FROM page WHERE id = ?", page) { it.text(0) })
        if (lines.isEmpty()) return
        val here = questions("WHERE q.page_id = ? ORDER BY (SELECT MIN(number) FROM seen s WHERE s.question_id = q.id AND s.page_id = q.page_id), q.id", page)
        val spots = LinkedHashMap(here.associate { it.id to Place.find(it.text, it.options, lines) })
        here.forEachIndexed { i, q -> if (spots.getValue(q.id).isEmpty()) spots[q.id] = Place.between(here.getOrNull(i - 1)?.let { spots.getValue(it.id).lastOrNull() }, here.getOrNull(i + 1)?.let { spots.getValue(it.id).firstOrNull() }) }
        val reasons = Place.explanations(spots, lines)
        for (q in here) db.run("UPDATE question SET place = ? WHERE id = ?", Place.pack(spots.getValue(q.id), reasons[q.id].orEmpty()), q.id)
    }

    /** Learning days start at 3 am, so a late evening still counts as the same day. */
    fun day(time: Instant = now()): Long = time.atZone(java.time.ZoneId.systemDefault()).minusHours(3).toLocalDate().toEpochDay()
}
