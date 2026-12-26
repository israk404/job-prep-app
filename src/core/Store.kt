package com.israk.jobprep.core

import kotlinx.serialization.json.*
import java.time.Instant

data class Page(val id: Long, val batch: Long, val file: Long, val no: Int, val part: Int, val mode: String, val text: String, val whole: Boolean, val images: Int, val state: String, val next: String?, val limits: Boolean = true) {
    /** The letters come from the file or the person, not from a picture. */
    val exact get() = mode != "image"
}

/** What the person wanted from some pages. */
data class Batch(val id: Long, val makes: Set<String>, val way: String, val exam: ExamHeading?, val single: Boolean, val low: Int?, val high: Int?, val wish: String?) {
    companion object {
        /** The pages name their exams; all of one exam; not from an exam. */
        const val FIND = "find"; const val ONE = "one"; const val NONE = "none"
    }
    /** True when new questions, notes or words are made out of a text, and not only printed questions copied. */
    val making get() = way == NONE || makes.any { it in Kind.CARDS }
    /** [page] false: the person wants back what was left out, so nothing is left out any more. */
    fun limits(page: Boolean) = if (!page) Limits() else Limits(exam.takeIf { single && way == ONE }, low, high, wish)
}

data class Question(
    val id: Long, val kind: String, val text: String, val options: List<String>, val answer: Int?, val printed: PrintedKey, val status: Status,
    val note: String?, val explanation: String?, val source: String?, val old: String?, val subject: String?, val topic: String?,
    val picture: Boolean, val doubt: String?, val checked: Boolean, val similarTo: Long?, val pageId: Long?,
    val review: Int, val place: String?, val more: String?, val changes: Boolean?, val fresh: Long?, val mine: Boolean, val made: Boolean, val form: String? = null, val marks: Int? = null, val tip: String? = null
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

    private fun load() = Finder().also { f -> db.query("SELECT id, text, options, kind FROM question WHERE kind IN ('mcq', 'written')") { Stored(it.long(0), it.text(1)!!, unpack(it.text(2)), it.text(3) == Kind.WRITTEN) }.forEach(f::put) }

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
        const val DIFFER = "Two readings of this question differ. Check the wording."
        private const val PAGE = "SELECT id, batch_id, file_id, no, part, mode, text, whole, images, state, next, limits FROM page"
        private const val QUESTION = "SELECT q.id, q.kind, q.text, q.options, q.answer, q.printed, q.status, q.note, q.explanation, q.source, q.old_explanation, q.subject, q.topic, q.picture, q.doubt, q.checked, q.similar_to, q.page_id, q.review, q.place, q.more, q.changes, q.fresh, q.mine, q.made, q.form, q.marks, q.tip FROM question q"
        private fun page(r: Row) = Page(r.long(0), r.long(1), r.long(2), r.int(3), r.int(4), r.text(5)!!, r.text(6)!!, r.int(7) == 1, r.int(8), r.text(9)!!, r.text(10), r.int(11) == 1)
        private fun question(r: Row) = Question(
            r.long(0), r.text(1)!!, r.text(2)!!, unpack(r.text(3)), r.intOrNull(4), unpackKey(r.text(5)), Status.valueOf(r.text(6)!!), r.text(7), r.text(8), r.text(9), r.text(10),
            r.text(11), r.text(12), r.int(13) == 1, r.text(14), r.int(15) == 1, if (r.isNull(16)) null else r.long(16), if (r.isNull(17)) null else r.long(17), r.int(18), r.text(19), r.text(20),
            r.intOrNull(21)?.let { it == 1 }, if (r.isNull(22)) null else r.long(22), r.int(23) == 1, r.int(24) == 1, r.text(25), r.intOrNull(26), r.text(27)
        )
    }

    fun setting(name: String): String? = db.one("SELECT value FROM setting WHERE name = ?", name) { it.text(0) }
    fun set(name: String, value: String?) = if (value == null) db.run("DELETE FROM setting WHERE name = ?", name) else db.run("INSERT OR REPLACE INTO setting(name, value) VALUES(?, ?)", name, value)

    /** Files the person wants to have read once more although they were added before. */
    fun wantsAgain(file: Long): Boolean = "$file" in setting("again").orEmpty().split(',')
    fun wantAgain(file: Long, on: Boolean) = set("again", (setting("again").orEmpty().split(',') - "$file" - "" + if (on) listOf("$file") else emptyList()).joinToString(",").ifEmpty { null })

    fun pages(where: String, vararg args: Any?): List<Page> = db.query("$PAGE WHERE $where", *args, map = ::page)
    fun questions(where: String, vararg args: Any?): List<Question> = db.query("$QUESTION $where", *args, map = ::question)
    fun question(id: Long): Question? = questions("WHERE q.id = ?", id).firstOrNull()

    fun batch(id: Long): Batch = db.one("SELECT id, makes, way, exam, single, low, high, wish FROM batch WHERE id = ?", id) { r ->
        Batch(r.long(0), r.text(1)?.split(',')?.toSet() ?: Kind.QUESTIONS, r.text(2)!!, r.text(3)?.let(Reading::jsonIn)?.let(Reading::heading), r.int(4) == 1, r.intOrNull(5), r.intOrNull(6), r.text(7))
    } ?: Batch(id, Kind.QUESTIONS, Batch.FIND, null, false, null, null, null)

    fun exams(): List<Exam> = db.query("SELECT id, name, post, year, named FROM exam ORDER BY id") {
        Exam(it.long(0), ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3)), it.int(4) == 1)
    }

    /** The stored exam with this heading, or a new one. */
    fun examFor(h: ExamHeading): Long = exams().firstOrNull { it.named && Exams.sameExam(it.heading, h) }?.also { if (it.heading.year == null && h.year != null) db.run("UPDATE exam SET year = ? WHERE id = ?", h.year, it.id) }?.id
        ?: db.insert("INSERT INTO exam(name, post, year, named, created) VALUES(?,?,?,1,?)", h.name, h.post, h.year, time)

    /** The exam the person chose or wrote: only the very same name counts as stored. */
    fun examNamed(h: ExamHeading): Long = exams().firstOrNull { it.named && Exams.exactly(it.heading, h) }?.id ?: db.insert("INSERT INTO exam(name, post, year, named, created) VALUES(?,?,?,1,?)", h.name, h.post, h.year, time)

    fun unnamedExam(): Long = db.insert("INSERT INTO exam(name, named, created) VALUES('', 0, ?)", time)

    /** Gives an unnamed exam its name. If that exam is already stored, the two become one. */
    fun nameExam(id: Long, h: ExamHeading) {
        val same = exams().firstOrNull { it.id != id && it.named && Exams.exactly(it.heading, h) }
        db.together {
            if (same != null) {
                db.run("UPDATE seen SET exam_id = ? WHERE exam_id = ?", same.id, id)
                db.run("DELETE FROM exam WHERE id = ?", id)
            } else db.run("UPDATE exam SET name = ?, post = ?, year = ?, named = 1 WHERE id = ?", h.name, h.post, h.year, id)
        }
    }

    sealed interface Added { val id: Long; data class New(override val id: Long) : Added; data class Known(override val id: Long, val filled: Boolean) : Added }

    /** Adds a question unless the very same one is stored. A stored one only gets what it was missing. [exam]: known when the person named it. */
    fun add(q: ReadQuestion, page: Page, doubt: String?, unsure: String?, exam: Long? = null): Added = db.together {
        val options = if (q.written) q.points else q.options
        val complete = q.written || Answers.isComplete(q.question, options)
        val twin = sameSpot(q, page) ?: finder.find(q.question, options, q.written)
        val match = twin?.second
        if (twin != null && (match == QuestionMatch.SAME)) {
            val old = question(twin.first.id)!!
            // What an AI made never changes a question that came from a source.
            val betterText = old.status == Status.INCOMPLETE && complete
            // The other source may print the same options in another order.
            val key = if (betterText) q.key else sameOption(q.key, options, old.options)
            val newKey = !q.made && key != PrintedKey.Missing && (old.printed == PrintedKey.Missing || betterText)
            // The answer an AI wrote to a written question was built on what a source prints, so another source does not replace it.
            val newWhy = !q.made && old.source != "printed" && old.source != "user" && q.explanation != null && (!q.written || old.explanation == null)
            // Read once more, a page may be cut better than before, so the question is shown where it was found now.
            val reread = old.pageId != null && old.pageId != page.id && db.count("SELECT COUNT(*) FROM page p JOIN file f ON f.id = p.file_id JOIN file n ON n.sha = f.sha WHERE p.id = ${old.pageId} AND n.id = ${page.file}") > 0
            if (betterText || reread) db.run("UPDATE question SET page_id = ?, place = NULL WHERE id = ?", page.id, old.id)
            // A letter that was printed elsewhere may belong to another order of the options.
            if (betterText && !newKey && !reread && old.pageId != page.id) db.run("UPDATE question SET printed = NULL WHERE id = ?", old.id)
            if (betterText) {
                db.run("UPDATE question SET text = ?, options = ?, status = ?, note = NULL, doubt = ?, checked = 0 WHERE id = ?", q.question, options.packed(), Status.NEEDS_REVIEW.name, unsure ?: doubt, old.id)
                finder.put(Stored(old.id, q.question, options, q.written))
            }
            if (newKey) db.run("UPDATE question SET printed = ?, answer = ?, checked = 0 WHERE id = ?", key.packed(), (key as? PrintedKey.Option)?.index, old.id)
            if (newWhy) db.run("UPDATE question SET explanation = ?, source = 'printed', checked = ${if (q.written) "1, note = NULL" else "0"} WHERE id = ?", q.explanation, old.id)
            if ((betterText || newKey || newWhy) && old.review == APPROVED) db.run("UPDATE question SET review = 0 WHERE id = ?", old.id)
            see(old.id, page.id, q.number, exam)
            return@together Added.Known(old.id, betterText || newKey || newWhy)
        }
        val status = if (!complete) Status.INCOMPLETE else Status.NEEDS_REVIEW
        val note = if (!complete) "A part of this question was not found." else if (unsure != null) DIFFER else null
        // A written question without an answer has nothing to check yet. One that an AI answered is looked at by another AI.
        val done = !complete || (q.written && (!q.made || q.explanation == null))
        val id = keep(if (q.written) Kind.WRITTEN else Kind.MCQ, q.question, options, page, (q.key as? PrintedKey.Option)?.index?.takeIf { it < options.size && !q.written }, q.key.packed(), status, note, q.explanation, if (q.made) "ai" else "printed", q.needsPicture, unsure ?: doubt, done, if (match == QuestionMatch.RELATED) twin.first.id else null, q.made)
        finder.put(Stored(id, q.question, options, q.written))
        if (q.written) db.run("UPDATE question SET form = ?, marks = ?, tip = ? WHERE id = ?", q.form ?: Written.SHORT, q.marks, q.tip, id)
        see(id, page.id, q.number, exam)
        Added.New(id)
    }

    /** The printed answer of [from], as it stands in the list [to]. Missing when that list does not hold it. */
    private fun sameOption(key: PrintedKey, from: List<String>, to: List<String>): PrintedKey {
        if (key !is PrintedKey.Option) return key
        val option = from.getOrNull(key.index) ?: return PrintedKey.Missing
        val same = Misread.exactly(option).let { e -> to.indices.filter { e.isNotEmpty() && Misread.exactly(to[it]) == e } }
        if (same.size == 1) return PrintedKey.Option(same[0])
        val want = BanglaText.key(option); val keys = to.map(BanglaText::key)
        return (keys.indices.filter { want.isNotEmpty() && keys[it] == want }.ifEmpty { keys.indices.filter { i -> minOf(keys[i].length, want.length) > 2 && (keys[i] in want || want in keys[i]) } }).singleOrNull()?.let { PrintedKey.Option(it) } ?: PrintedKey.Missing
    }

    private fun keep(kind: String, text: String, options: List<String>, page: Page, answer: Int? = null, printed: String? = null, status: Status = Status.NEEDS_REVIEW, note: String? = null, explanation: String? = null, source: String? = null, picture: Boolean = false, doubt: String? = null, checked: Boolean = false, similar: Long? = null, made: Boolean = true): Long {
        val id = freshId()
        db.run(
            "INSERT INTO question(id, kind, text, options, answer, printed, status, note, explanation, source, picture, doubt, checked, similar_to, page_id, created, made) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            id, kind, text, options.packed(), answer, printed, status.name, note, explanation, source.takeIf { explanation != null }, if (picture) 1 else 0, doubt, if (checked) 1 else 0, similar, page.id, time, if (made) 1 else 0
        )
        return id
    }

    /** Notes and words with the same heading or word. There are few enough to look through. */
    private fun cards(kind: String, text: String): List<Question> { val k = BanglaText.key(text); return db.query("SELECT id, text FROM question WHERE kind = ?", kind) { it.long(0) to it.text(1)!! }.filter { BanglaText.key(it.second) == k }.mapNotNull { question(it.first) } }

    /** Adds a note, unless one with the same heading already says the same. */
    fun add(n: ReadNote, page: Page): Added = db.together {
        val mine = BanglaText.grams(n.lines.joinToString(" "), 3)
        cards(Kind.NOTE, n.title).firstOrNull { Repeats.similarity(BanglaText.grams(it.options.joinToString(" "), 3), mine) >= 0.8 }?.let { see(it.id, page.id, null, null); return@together Added.Known(it.id, false) }
        val id = keep(Kind.NOTE, n.title, n.lines, page, note = n.doubt)
        if (n.tip != null) db.run("UPDATE question SET tip = ? WHERE id = ?", n.tip, id)
        see(id, page.id, null, null)
        Added.New(id)
    }

    /** Adds a word. One that is there already only gets what it was missing. */
    fun add(w: ReadWord, page: Page): Added = db.together {
        val lines = listOf(w.meaning, w.same.orEmpty(), w.opposite.orEmpty(), w.example.orEmpty())
        cards(Kind.WORD, w.word).firstOrNull()?.let { old ->
            val filled = List(4) { i -> old.options.getOrNull(i).orEmpty().ifEmpty { lines[i] } }
            // A word the person has approved is not changed behind their back.
            val more = old.review == WAITING && (filled != old.options || old.tip == null && w.tip != null)
            if (more) db.run("UPDATE question SET options = ?, tip = COALESCE(tip, ?), checked = 0 WHERE id = ?", filled.packed(), w.tip, old.id)
            see(old.id, page.id, null, null); return@together Added.Known(old.id, more)
        }
        val id = keep(Kind.WORD, w.word, lines, page)
        if (w.tip != null) db.run("UPDATE question SET tip = ? WHERE id = ?", w.tip, id)
        see(id, page.id, null, null)
        Added.New(id)
    }

    /** Puts a question straight into the bank that the person has seen and wants to keep. It belongs to no page and no exam. */
    fun own(text: String, options: List<String>, answer: Int, explanation: String?, note: String, subject: String?, topic: String?): Long = db.together {
        val id = freshId()
        db.run("INSERT INTO question(id, kind, text, options, answer, printed, status, note, explanation, source, subject, topic, checked, created, review, reviewed, changes, fresh, mine, made) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,1,?,1,?,0,?,1,1)",
            id, Kind.MCQ, text, options.packed(), answer, answer.toString(), Status.VERIFIED.name, note, explanation, if (explanation == null) null else "ai", subject, topic, time, time, time)
        finder.put(Stored(id, text, options))
        id
    }

    /** A question about the news, written by an AI that has searched the web. [note]: the address of its source. Our own AIs do not know such facts, so they are not asked about it. */
    fun fromWeb(text: String, options: List<String>, answer: Int, explanation: String, note: String, subject: String, topic: String?, page: Long): Long {
        val id = freshId()
        db.run("INSERT INTO question(id, kind, text, options, answer, printed, status, note, explanation, source, subject, topic, checked, page_id, created, review, changes, mine, made) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,1,?,?,0,1,1,1)",
            id, Kind.MCQ, text, options.packed(), answer, answer.toString(), Status.VERIFIED.name, note, explanation, News.WEB, subject, topic, page, time)
        db.run("INSERT INTO seen(question_id, page_id) VALUES(?, ?)", id, page)
        finder.put(Stored(id, text, options))
        return id
    }

    /** The same number on a neighbouring page of the same file is the same question, cut by a page break. The pages may have been read on different days. */
    private fun sameSpot(q: ReadQuestion, page: Page): Pair<Stored, QuestionMatch>? {
        if (q.number == null) return null
        val near = db.query(
            // The parts of a written question stand on one page under one number.
            "SELECT q.id, q.text, q.options FROM seen s JOIN question q ON q.id = s.question_id JOIN page p ON p.id = s.page_id WHERE p.file_id IN (SELECT f.id FROM file f JOIN file n ON n.sha = f.sha WHERE n.id = ?) AND s.number = ? AND p.no BETWEEN ${page.no - 1} AND ${page.no + 1} AND q.kind = ?" + if (q.written) " AND p.id <> ${page.id}" else "",
            page.file, q.number, if (q.written) Kind.WRITTEN else Kind.MCQ
        ) { Stored(it.long(0), it.text(1)!!, unpack(it.text(2)), q.written) }
        if (q.written) return near.firstOrNull { Repeats.sameWritten(it.text, q.question) == QuestionMatch.SAME }?.let { it to QuestionMatch.SAME }
        val g = BanglaText.grams(q.question, 3)
        return near.firstOrNull { Repeats.similarity(BanglaText.grams(it.text, 3), g) >= 0.8 }?.let { it to QuestionMatch.SAME }
    }

    private fun see(question: Long, page: Long, number: Int?, exam: Long?) {
        db.run("INSERT OR IGNORE INTO seen(question_id, exam_id, page_id, number) VALUES(?, ?, ?, ?)", question, exam, page, number)
        if (exam != null) db.run("UPDATE seen SET exam_id = ? WHERE question_id = ? AND page_id = ? AND exam_id IS NULL", exam, question, page)
    }

    /**
     * For questions from before 0.7.4. The number of the book stood in some texts, so two equal readings seemed to differ, and
     * a hint such as "Answer it page 334" was taken for an answer. Returns how many were changed.
     */
    fun clean(): Int = db.together {
        val numbers = HashMap<Long, Int>(); db.query("SELECT question_id, number FROM seen WHERE number IS NOT NULL") { it.long(0) to it.int(1) }.forEach { (q, n) -> numbers.putIfAbsent(q, n) }
        var n = 0
        for (q in questions("WHERE q.kind IN ('mcq', 'written') AND q.made = 0 AND COALESCE(q.source, '') <> 'user'")) {
            val number = numbers[q.id]; val text = Reading.bare(q.text, number, q.options.isNotEmpty() && q.kind == Kind.MCQ).ifEmpty { q.text }
            val other = q.doubt?.takeIf { it.startsWith("{") }?.let(Reading::jsonIn)?.let { o -> with(Reading) { Reading.bare(o["q"].text().orEmpty(), number, true) to unpack(o["o"].text()) } }
            val same = other != null && Misread.agree(text, q.options, other.first, other.second)
            val doubt = if (other == null) q.doubt else if (same) null else buildJsonObject { put("q", other.first); put("o", other.second.packed()) }.toString()
            val hint = q.source == "printed" && Reading.elsewhere(q.explanation)
            if (text == q.text && doubt == q.doubt && !hint) continue
            db.run("UPDATE question SET text = ?, doubt = ?, note = CASE WHEN note = ? AND ? THEN NULL ELSE note END WHERE id = ?", text, doubt, DIFFER, if (same) 1 else 0, q.id)
            // Without an answer it is written by the AI the next time, or when the person asks for it.
            if (hint) db.run("UPDATE question SET explanation = NULL, source = NULL" + (if (q.kind == Kind.WRITTEN) ", options = '[]', note = NULL, status = 'NEEDS_REVIEW'" else "") + " WHERE id = ?", q.id)
            if (text != q.text) finder.put(Stored(q.id, text, q.options, q.kind == Kind.WRITTEN))
            n++
        }
        n
    }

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
        val here = questions("WHERE q.page_id = ? AND q.made = 0 ORDER BY (SELECT MIN(number) FROM seen s WHERE s.question_id = q.id AND s.page_id = q.page_id), q.id", page)
        val spots = LinkedHashMap(here.associate { it.id to Place.find(it.text, it.options, lines) })
        here.forEachIndexed { i, q -> if (spots.getValue(q.id).isEmpty()) spots[q.id] = Place.between(here.getOrNull(i - 1)?.let { spots.getValue(it.id).lastOrNull() }, here.getOrNull(i + 1)?.let { spots.getValue(it.id).firstOrNull() }) }
        val reasons = Place.explanations(spots, lines)
        for (q in here) {
            // Where something is missing, the person sees everything down to the next question.
            val open = q.kind == Kind.MCQ && q.status == Status.INCOMPLETE
            db.run("UPDATE question SET place = ? WHERE id = ?", if (open) Place.pack(Place.reaching(spots.getValue(q.id), spots.values)) else Place.pack(spots.getValue(q.id), reasons[q.id].orEmpty()), q.id)
        }
    }

    /** Learning days start at 3 am, so a late evening still counts as the same day. */
    fun day(time: Instant = now()): Long = time.atZone(java.time.ZoneId.systemDefault()).minusHours(3).toLocalDate().toEpochDay()
}
