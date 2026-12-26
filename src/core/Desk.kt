package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*
import java.time.LocalDate

/** The review desk: nothing is learned or tested before the person has approved it here. */
class Desk(private val store: Store, private val files: Files, private val words: Words) {
    private val db = store.db

    companion object {
        /** After this many days an answer that can change is worth another look. Shortly before the exam it is sooner. */
        private const val STALE = 180
        private const val STALE_NEAR = 45
    }

    fun waiting() = db.count("SELECT COUNT(*) FROM question WHERE review = 0")

    // ---- answers that change with time ----

    /** Approved questions whose answer can change with time and was not confirmed for long. */
    private fun stale(): String {
        val exam = store.setting("exam.date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.toEpochDay()?.minus(LocalDate.now().toEpochDay())
        val days = if (exam != null && exam in 0..STALE_NEAR.toLong()) STALE_NEAR else STALE
        return "q.review = 1 AND q.changes = 1 AND COALESCE(q.fresh, q.reviewed, 0) < ${store.now().toEpochMilli() - days * 86_400_000L}"
    }

    fun outdated() = db.count("SELECT COUNT(*) FROM question q WHERE ${stale()}")

    /** Only what is needed to tell clear questions from the others, because this is asked for very often. */
    private class Waiting(val id: Long, val kind: String, val page: Long?, val why: String?)

    /** Everything that waits, in the order it stands on the pages, so the eyes just move down the picture. */
    private fun waiting(exam: Long?): List<Waiting> {
        return db.query("SELECT q.id, q.kind, q.page_id, q.checked, q.doubt, q.status, q.answer, q.options, q.changes, q.picture, q.source, COALESCE(q.note, '') IN ('', '${Store.DIFFER}') FROM question q WHERE q.review = ${Store.WAITING}${from(exam)} ORDER BY $ORDER LIMIT 20000") { r ->
            val status = Status.valueOf(r.text(5)!!)
            Waiting(r.long(0), r.text(1)!!, if (r.isNull(2)) null else r.long(2), hold(r.text(1)!!, r.int(3) == 1, r.text(4), status, r.intOrNull(6), unpack(r.text(7)), r.int(8) == 1 && !r.isNull(8), r.int(9) == 1, r.text(10), r.int(11) == 1))
        }
    }
    private fun from(exam: Long?) = if (exam != null) " AND q.id IN (SELECT question_id FROM seen WHERE exam_id = $exam)" else ""
    private val ORDER = "q.page_id, (SELECT MIN(s.number) FROM seen s WHERE s.question_id = q.id AND s.page_id = q.page_id), q.id"

    /** filter: look (needs a look of its own), ready (nothing speaks against it), all, old or rejected. kind and exam narrow it down. [running]: the AI is at work. */
    fun queue(a: JsonObject, running: Boolean = false): JsonElement = buildJsonObject {
        val want = a["filter"].text() ?: "all"; val exam = a["exam"].text()?.toLongOrNull(); val kind = a["kind"].text()?.takeIf { it in Kind.ALL }
        // What the AI is about to check is not shown before that is done.
        val (busy, all) = waiting(exam).partition { running && it.why == "open" }; val open = all.filter { kind == null || it.kind == kind }; val ready = open.filter { it.why == null }
        val rejected = "q.review = ${Store.REJECTED}${from(exam)}"
        putJsonObject("counts") {
            put("all", open.size); put("look", open.size - ready.size); put("ready", ready.size); put("checking", busy.size); put("old", outdated()); put("rejected", db.count("SELECT COUNT(*) FROM question WHERE review = ${Store.REJECTED}"))
            putJsonObject("kinds") { Kind.ALL.forEach { k -> put(k, all.count { it.kind == k }) } }
        }
        val list = when (want) { "look" -> open.filter { it.why != null }; "ready" -> ready; else -> open }
        putJsonArray("ids") {
            if (want == "old" || want == "rejected") db.query("SELECT q.id FROM question q WHERE ${if (want == "old") stale() else rejected} ORDER BY $ORDER LIMIT 5000") { it.long(0) }.forEach { add(it) } else list.take(5000).forEach { add(it.id) }
        }
        if (want == "look") {
            putJsonObject("held") { list.groupingBy { it.why!! }.eachCount().forEach { (k, n) -> put(k, n) } }
            // Pages the phone has read only in part: their words can still be compared.
            val pages = list.filter { it.why == "unread" }.mapNotNull { it.page }.distinct()
            putJsonArray("pages") { pages.mapNotNull { p -> db.one("SELECT images FROM page WHERE id = ? AND lines IS NULL AND images > 0", p) { it.int(0) }?.let { p to it } }.forEach { (p, n) -> addJsonObject { put("id", p); put("images", n) } } }
        }
        putJsonArray("exams") {
            db.query("SELECT e.id, e.name, e.post, e.year, e.named, COUNT(DISTINCT q.id) FROM question q JOIN seen s ON s.question_id = q.id JOIN exam e ON e.id = s.exam_id WHERE q.review = 0 GROUP BY e.id ORDER BY e.id DESC") {
                buildJsonObject { put("id", it.long(0)); put("title", if (it.int(4) == 1) title(ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3))) else null); put("count", it.int(5)) }
            }.forEach { add(it) }
        }
    }

    fun title(h: ExamHeading) = listOfNotNull(h.name, h.post, h.year?.toString()?.takeIf { it !in BanglaText.asciiDigits(h.name) }).joinToString(", ")

    // ---- approving many at once ----

    private var bank: Map<String, Int> = emptyMap()
    private var bankOf = -1

    /** How many approved questions hold each word. Counted again after a few dozen new ones. */
    private fun bank(): Map<String, Int> {
        val n = db.count("SELECT COUNT(*) FROM question WHERE review = 1")
        if (bankOf >= 0 && kotlin.math.abs(n - bankOf) < 25) return bank
        val out = HashMap<String, Int>()
        db.query("SELECT text, options FROM question WHERE review = 1") { it.text(0)!! + " " + it.text(1) }.forEach { t -> BanglaText.words(t).toSet().forEach { w -> out[w] = (out[w] ?: 0) + 1 } }
        bank = out; bankOf = n
        return out
    }

    /** Counting the bank takes a while when it is large, so it is only asked for a word the list does not have. */
    private fun known(word: String) = words.known(word) || words.known(word, bank())

    /** The words of a question that neither another reading nor the word list knows. */
    fun unclear(q: Question): List<String> = if (q.doubt == null || q.doubt.startsWith("{")) emptyList() else unpack(q.doubt).filter { !known(it) }

    /** Why the person has to look at a question alone, or null when it may be approved together with others. */
    fun hold(q: Question): String? = hold(q.kind, q.checked, q.doubt, q.status, q.answer, q.options, q.changes == true, q.picture, q.source, q.note == null || q.note == Store.DIFFER)

    /** [source]: where the explanation or model answer comes from. [silent]: no AI has said anything about it. */
    private fun hold(kind: String, checked: Boolean, doubt: String?, status: Status, answer: Int?, options: List<String>, changes: Boolean, picture: Boolean, source: String?, silent: Boolean): String? = when {
        status == Status.INCOMPLETE -> "missing"
        // The AI has not looked at it, or has not written its answer yet.
        !checked || kind == Kind.WRITTEN && silent && (source == null && options.isEmpty() || source == "printed") -> "open"
        doubt?.startsWith("{") == true -> "differ"
        // Nobody but the person can compare fresh news with its source.
        source == News.WEB -> "news"
        kind == Kind.WRITTEN -> when {
            source == null && options.isEmpty() || source == "printed" -> "written"
            status != Status.VERIFIED -> if (source == "ai") "problem" else "written"
            doubt == Misread.NOT_COMPARED -> "unread"
            doubt != null && unpack(doubt).any { !known(it) } -> "word"
            else -> "time".takeIf { changes }
        }
        // Another AI has read notes and words.
        kind != Kind.MCQ -> if (status == Status.VERIFIED) "time".takeIf { changes } else "problem"
        status == Status.NEEDS_REVIEW -> "differ"
        status == Status.NO_CORRECT_OPTION || answer == null -> "none"
        doubt == Misread.NOT_COMPARED -> "unread"
        Misread.identicalOptions(options) || options.size < 2 || (doubt != null && unpack(doubt).any { !known(it) }) -> "word"
        changes -> "time"
        picture -> "drawing"
        else -> null
    }

    /** Approves those of [ids] that nothing speaks against. The others keep waiting for a look of their own. */
    fun approveMany(ids: List<Long>): JsonElement {
        val good = ids.mapNotNull(store::question).filter { it.review == Store.WAITING && hold(it) == null }.map { it.id }
        if (good.isEmpty()) throw Refused("None of these can be approved together. Open them one by one.")
        val t = remember(good, bulk = true)
        val now = store.now().toEpochMilli()
        db.together {
            good.forEach { db.run("UPDATE question SET review = 1, reviewed = ?, fresh = ?, reread = 0, doubt = NULL WHERE id = ?", now, now, it) }
            // What the AI added is no longer marked once the person has approved it.
            good.mapNotNull(store::question).filter { it.kind == Kind.NOTE && it.options.any(Notes::added) }.forEach { db.run("UPDATE question SET options = ? WHERE id = ?", it.options.map(Notes::own).packed(), it.id) }
            log(good.size, bulk = true)
        }
        return buildJsonObject { put("undo", t); put("left", waiting()); put("approved", good.size); put("held", ids.size - good.size) }
    }

    // ---- deciding ----

    private class Before(val rows: List<Pair<Long, List<Any?>>>, val day: Long, val counted: Int, val bulk: Boolean)
    private val KEEP = listOf("text", "options", "answer", "status", "note", "explanation", "source", "old_explanation", "subject", "topic", "doubt", "checked", "review", "reviewed", "place", "changes", "fresh", "mine", "form", "marks", "tip")
    private val NUMBERS = setOf("answer", "checked", "review", "reviewed", "changes", "fresh", "mine", "marks")
    private val undo = LinkedHashMap<Long, Before>()
    private var token = 0L

    private fun remember(ids: List<Long>, bulk: Boolean = false): Long {
        val rows = ids.map { id -> id to (db.one("SELECT ${KEEP.joinToString(",")} FROM question WHERE id = ?", id) { r -> KEEP.indices.map { i -> if (r.isNull(i)) null else if (KEEP[i] in NUMBERS) r.long(i) else r.text(i) } } ?: throw Refused("This question no longer exists.")) }
        undo[++token] = Before(rows, store.day(), rows.count { it.second[KEEP.indexOf("review")] == 0L }, bulk)
        while (undo.size > 30) undo.remove(undo.keys.first())
        return token
    }

    /** Work at the desk is written down by day, apart from the questions, so it stays with the person's progress. */
    private fun log(n: Int, bulk: Boolean, day: Long = store.day()) {
        if (n == 0) return
        db.run("INSERT OR IGNORE INTO desk(day) VALUES(?)", day)
        db.run("UPDATE desk SET ${if (bulk) "bulk = MAX(0, bulk + ?)" else "done = MAX(0, done + ?)"} WHERE day = ?", n, day)
    }

    /** Takes back the last decision. Returns the question it was about, or 0 for many. */
    fun undo(t: Long): Long {
        val b = undo.remove(t) ?: throw Refused("This can no longer be undone.")
        db.together {
            for ((id, row) in b.rows) db.run("UPDATE question SET ${KEEP.joinToString(",") { "$it = ?" }} WHERE id = ?", *row.toTypedArray(), id)
            log(-b.counted, b.bulk, b.day)
        }
        b.rows.forEach { (id, _) -> store.question(id)?.takeIf { it.kind in Kind.QUESTIONS }?.let { store.finder.put(Stored(it.id, it.text, it.options, it.kind == Kind.WRITTEN)) } }
        return b.rows.singleOrNull()?.first ?: 0
    }

    private data class Place(val subject: String?, val topic: String?, val mine: Boolean, val changes: Boolean?)

    /** The folder the person chose. No subject is better than a wrong one: such a question is sorted later instead of ending up under "other". */
    private fun place(q: Question, a: JsonObject): Place {
        val subject = if ("subject" in a) a["subject"].text()?.ifEmpty { null } else q.subject
        val topic = if ("topic" in a) a["topic"].text()?.ifEmpty { null } else if (subject != q.subject) null else q.topic
        return Place(subject, topic, q.mine || (subject != null && (subject != q.subject || topic != q.topic)), if ("changes" in a) a["changes"].text()?.let { it == "true" } else q.changes)
    }

    /** Notes, words and written questions: "options" holds the lines, the four parts of a word, or the points of an answer. */
    private fun card(q: Question, a: JsonObject, approve: Boolean) {
        val text = a["text"].text()?.trim() ?: q.text
        // What the AI added is no longer marked once the person has seen it.
        val had = if (q.kind == Kind.NOTE) q.options.map(Notes::own) else q.options
        val given = (a["options"] as? JsonArray)?.map { it.text().orEmpty().trim() } ?: had
        val lines = when (q.kind) { Kind.NOTE -> given.map(Notes::tidy).filter { it.isNotEmpty() }; Kind.WORD -> List(4) { given.getOrNull(it).orEmpty() }; else -> given.filter { it.isNotEmpty() } }
        if (text.isEmpty()) throw Refused(when (q.kind) { Kind.NOTE -> "The note needs a heading."; Kind.WORD -> "The word is missing."; else -> "The question has no text yet." })
        if (q.kind == Kind.NOTE && lines.isEmpty()) throw Refused("The note is empty.")
        if (q.kind == Kind.WORD && lines[0].isEmpty()) throw Refused("Write the meaning first.")
        val explanation = if ("explanation" in a) a["explanation"].text()?.trim()?.ifEmpty { null } else q.explanation
        val tip = if ("tip" in a) a["tip"].text()?.trim()?.ifEmpty { null } else q.tip
        val p = place(q, a); val changed = text != q.text || lines != had || explanation != q.explanation
        db.run("UPDATE question SET text = ?, options = ?, explanation = ?, tip = ?, source = ?, subject = ?, topic = ?, mine = ?, changes = ?, doubt = NULL, status = ?, note = ? WHERE id = ?",
            text, lines.packed(), explanation, tip, if (explanation != q.explanation) "user" else q.source, p.subject, p.topic, if (p.mine) 1 else 0, p.changes?.let { if (it) 1 else 0 }, if (approve) Status.VERIFIED.name else q.status.name, if (changed) "You wrote this." else q.note, q.id)
        if (q.kind == Kind.WRITTEN) {
            store.finder.put(Stored(q.id, text, lines, true))
            db.run("UPDATE question SET form = ?, marks = ? WHERE id = ?", a["form"].text()?.takeIf { it in Written.FORMS } ?: q.form ?: Written.SHORT, if ("marks" in a) a["marks"].int()?.takeIf { it in 1..200 } else q.marks, q.id)
        }
    }

    /** Saves what the person wrote. Their words always win and are never changed by an AI again. */
    private fun write(q: Question, a: JsonObject, mustAnswer: Boolean) {
        if (q.kind != Kind.MCQ) return card(q, a, mustAnswer)
        val text = a["text"].text()?.trim() ?: q.text
        val options = (a["options"] as? JsonArray)?.map { it.text().orEmpty().trim() } ?: q.options
        val none = if ("none" in a) a["none"].yes() else q.status == Status.NO_CORRECT_OPTION
        val answer = if (none) null else if ("answer" in a) a["answer"].int() else q.answer
        if (text.isEmpty()) throw Refused("The question has no text yet.")
        if (options.size < 2 || options.any { it.isEmpty() }) throw Refused("Every option needs text.")
        if (options.map { BanglaText.asciiDigits(BanglaText.tidy(it)) }.toSet().size < options.size && mustAnswer) throw Refused("Two options are the same. Compare them with the picture.")
        if (mustAnswer && !none && (answer == null || answer !in options.indices)) throw Refused("Tap the circle of the right answer first.")
        val explanation = if ("explanation" in a) a["explanation"].text()?.trim()?.ifEmpty { null } else q.explanation
        val (subject, topic, mine, changes) = place(q, a)
        val settled = none == (q.status == Status.NO_CORRECT_OPTION) && answer == q.answer && q.status in setOf(Status.VERIFIED, Status.AI_ANSWER, Status.NO_CORRECT_OPTION)
        val status = when { settled -> q.status; !mustAnswer && answer == null && !none -> q.status; none -> Status.NO_CORRECT_OPTION; else -> Status.VERIFIED }
        db.run(
            "UPDATE question SET text = ?, options = ?, answer = ?, status = ?, note = ?, explanation = ?, source = ?, subject = ?, topic = ?, mine = ?, changes = ?, doubt = NULL WHERE id = ?",
            text, options.packed(), answer, status.name, if (settled) q.note else "You chose this answer.", explanation, if (explanation != q.explanation) "user" else q.source, subject, topic, if (mine) 1 else 0, changes?.let { if (it) 1 else 0 }, q.id
        )
        // A longer explanation belongs to the old wording or the old answer.
        if (text != q.text || options != q.options || answer != q.answer) db.run("UPDATE question SET more = NULL WHERE id = ?", q.id)
        store.finder.put(Stored(q.id, text, options))
    }

    fun approve(a: JsonObject, id: Long): JsonElement {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        val t = remember(listOf(id)); val now = store.now().toEpochMilli()
        try {
            db.together {
                write(q, a, true)
                // Correcting a question that is in the bank already is no new work at the desk, and it does not move the day it was approved.
                db.run("UPDATE question SET reviewed = CASE WHEN review = 1 THEN COALESCE(reviewed, ?) ELSE ? END, review = 1, fresh = ?, checked = 1, reread = 0 WHERE id = ?", now, now, now, id)
                if (q.review == Store.WAITING) log(1, false)
            }
        } catch (e: Refused) { undo.remove(t); throw e }
        return done(t)
    }

    /** Keeps edits without approving yet. */
    fun save(a: JsonObject, id: Long) { store.question(id)?.let { q -> db.together { write(q, a, false) } } }

    fun reject(ids: List<Long>): JsonElement {
        val t = remember(ids)
        db.together {
            ids.forEach { db.run("UPDATE question SET review = 2, reviewed = ?, reread = 0 WHERE id = ?", store.now().toEpochMilli(), it) }
            log(undo.getValue(t).counted, ids.size > 1)
        }
        return done(t)
    }

    /** Sends questions back to the desk, for example from the bank or from the rejected list. */
    fun reopen(ids: List<Long>) = db.together { ids.forEach { db.run("UPDATE question SET review = 0 WHERE id = ?", it) } }

    private fun done(t: Long?) = buildJsonObject { put("undo", t); put("left", waiting()) }

    // ---- asking the AI again ----

    fun keepCrop(id: Long, jpeg: ByteArray) = files.write(crop(id), jpeg)

    /** [answers]: solve again and check the explanation. [reading]: copy the text again from its picture. */
    fun recheck(ids: List<Long>, answers: Boolean, reading: Boolean) = db.together {
        for (id in ids) {
            if (answers) { db.run("DELETE FROM vote WHERE question_id = ?", id); db.run("UPDATE question SET checked = 0, note = NULL WHERE id = ? AND status <> 'INCOMPLETE'", id) }
            if (reading) db.run("UPDATE question SET reread = 1 WHERE id = ?", id)
        }
    }

    // ---- finding questions on their pictures ----

    fun saveLines(page: Long, lines: JsonElement, text: String?) = db.together {
        db.run("UPDATE page SET lines = ? WHERE id = ?", lines.toString(), page)
        if (text != null) {
            db.run("UPDATE page SET text = ?, whole = 1 WHERE id = ? AND whole = 0", text, page)
            // Now that the phone has read the whole page, the words can be compared.
            store.questions("WHERE q.page_id = ? AND q.doubt = '${Misread.NOT_COMPARED}'", page).forEach { q -> db.run("UPDATE question SET doubt = ? WHERE id = ?", Misread.unseenWords(q.text, q.options, listOf(text)).ifEmpty { null }?.packed(), q.id) }
        }
        store.locate(page)
    }
}
