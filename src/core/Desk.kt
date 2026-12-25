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
        private const val DIFFER = "q.checked = 1 AND (q.status = 'NEEDS_REVIEW' OR q.doubt LIKE '{%')"
        private const val MISSING = "q.status = 'INCOMPLETE'"
        private const val READY = "q.checked = 1 AND q.status IN ('VERIFIED', 'AI_ANSWER', 'NO_CORRECT_OPTION') AND (q.doubt IS NULL OR q.doubt NOT LIKE '{%')"
        private const val UNCHECKED = "q.checked = 0 AND q.status <> 'INCOMPLETE' AND q.kind = 'mcq'"
        private val FILTERS = linkedMapOf("all" to "1 = 1", "differ" to DIFFER, "missing" to MISSING, "ready" to READY, "waiting" to UNCHECKED, "written" to "q.kind = 'written'")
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

    /** Which questions wait, in the order they stand on their pages, so the eyes just move down the picture. */
    fun queue(a: JsonObject): JsonElement = buildJsonObject {
        val want = a["filter"].text() ?: "all"
        val exam = a["exam"].text()?.toLongOrNull()
        val from = if (exam != null) " AND q.id IN (SELECT question_id FROM seen WHERE exam_id = $exam)" else ""
        val open = "q.review = ${Store.WAITING}$from"
        val which = when (want) { "rejected" -> "q.review = ${Store.REJECTED}$from"; "old" -> stale(); else -> "$open AND ${FILTERS[want] ?: "1 = 1"}" }
        putJsonObject("counts") {
            FILTERS.forEach { (k, sql) -> put(k, db.count("SELECT COUNT(*) FROM question q WHERE $open AND $sql")) }
            put("old", outdated()); put("rejected", db.count("SELECT COUNT(*) FROM question WHERE review = ${Store.REJECTED}"))
        }
        putJsonArray("ids") {
            db.query("SELECT q.id FROM question q WHERE $which ORDER BY q.page_id, (SELECT MIN(s.number) FROM seen s WHERE s.question_id = q.id AND s.page_id = q.page_id), q.id LIMIT 5000") { it.long(0) }.forEach { add(it) }
        }
        if (want == "ready") {
            val bank = bank(); val held = LinkedHashMap<String, Int>()
            putJsonArray("clear") { store.questions("WHERE $which").forEach { q -> val why = hold(q, bank); if (why == null) add(q.id) else held[why] = (held[why] ?: 0) + 1 } }
            putJsonObject("held") { held.forEach { (k, n) -> put(k, n) } }
            // Pages the phone has read only in part: their words can still be compared.
            putJsonArray("pages") { db.query("SELECT DISTINCT p.id, p.images FROM question q JOIN page p ON p.id = q.page_id WHERE $which AND q.doubt = '${Misread.NOT_COMPARED}' AND p.lines IS NULL AND p.images > 0") { buildJsonObject { put("id", it.long(0)); put("images", it.int(1)) } }.forEach { add(it) } }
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

    /** The words of a question that neither another reading nor the word list knows. */
    fun unclear(q: Question, bank: Map<String, Int> = bank()): List<String> = if (q.doubt == null || q.doubt.startsWith("{")) emptyList() else unpack(q.doubt).filter { !words.known(it, bank) }

    /** Why the person has to look at a question alone, or null when it may be approved together with others. */
    fun hold(q: Question, bank: Map<String, Int>): String? = when {
        q.kind != "mcq" || !q.checked || (q.doubt?.startsWith("{") == true) || q.status !in setOf(Status.VERIFIED, Status.AI_ANSWER, Status.NO_CORRECT_OPTION) -> "open"
        q.status == Status.NO_CORRECT_OPTION || q.answer == null -> "none"
        q.doubt == Misread.NOT_COMPARED -> "unread"
        Misread.identicalOptions(q.options) || q.options.size < 2 || unclear(q, bank).isNotEmpty() -> "word"
        q.changes == true -> "time"
        q.picture -> "drawing"
        else -> null
    }

    /** Approves those of [ids] that nothing speaks against. The others keep waiting for a look of their own. */
    fun approveMany(ids: List<Long>): JsonElement {
        val bank = bank()
        val good = ids.mapNotNull(store::question).filter { it.review == Store.WAITING && hold(it, bank) == null }.map { it.id }
        if (good.isEmpty()) throw Refused("None of these can be approved together. Open them one by one.")
        val t = remember(good, bulk = true)
        val now = store.now().toEpochMilli()
        db.together {
            good.forEach { db.run("UPDATE question SET review = 1, reviewed = ?, fresh = ?, reread = 0, doubt = NULL WHERE id = ?", now, now, it) }
            log(good.size, bulk = true)
        }
        return buildJsonObject { put("undo", t); put("left", waiting()); put("approved", good.size); put("held", ids.size - good.size) }
    }

    // ---- deciding ----

    private class Before(val rows: List<Pair<Long, List<Any?>>>, val day: Long, val counted: Int, val bulk: Boolean)
    private val KEEP = listOf("text", "options", "answer", "status", "note", "explanation", "source", "old_explanation", "subject", "topic", "doubt", "checked", "review", "reviewed", "place", "changes", "fresh", "mine")
    private val NUMBERS = setOf("answer", "checked", "review", "reviewed", "changes", "fresh", "mine")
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
        b.rows.forEach { (id, _) -> store.question(id)?.let { store.finder.put(Stored(it.id, it.text, it.options)) } }
        return b.rows.singleOrNull()?.first ?: 0
    }

    /** Saves what the person wrote. Their words always win and are never changed by an AI again. */
    private fun write(q: Question, a: JsonObject, mustAnswer: Boolean) {
        val text = a["text"].text()?.trim() ?: q.text
        val options = (a["options"] as? JsonArray)?.map { it.text().orEmpty().trim() } ?: q.options
        val none = if ("none" in a) a["none"].yes() else q.status == Status.NO_CORRECT_OPTION
        val answer = if (none) null else if ("answer" in a) a["answer"].int() else q.answer
        if (text.isEmpty()) throw Refused("The question has no text yet.")
        if (q.kind == "mcq") {
            if (options.size < 2 || options.any { it.isEmpty() }) throw Refused("Every option needs text.")
            if (options.map { BanglaText.asciiDigits(BanglaText.tidy(it)) }.toSet().size < options.size && mustAnswer) throw Refused("Two options are the same. Compare them with the picture.")
            if (mustAnswer && !none && (answer == null || answer !in options.indices)) throw Refused("Tap the circle of the right answer first.")
        }
        val explanation = if ("explanation" in a) a["explanation"].text()?.trim()?.ifEmpty { null } else q.explanation
        // No subject is better than a wrong one: such a question is sorted later instead of ending up under "other".
        val subject = if ("subject" in a) a["subject"].text()?.ifEmpty { null } else q.subject
        val topic = if ("topic" in a) a["topic"].text()?.ifEmpty { null } else if (subject != q.subject) null else q.topic
        val mine = q.mine || (subject != null && (subject != q.subject || topic != q.topic))
        val changes = if ("changes" in a) a["changes"].text()?.let { it == "true" } else q.changes
        val settled = none == (q.status == Status.NO_CORRECT_OPTION) && answer == q.answer && q.status in setOf(Status.VERIFIED, Status.AI_ANSWER, Status.NO_CORRECT_OPTION)
        val status = when { q.kind == "written" || settled -> q.status; !mustAnswer && answer == null && !none -> q.status; none -> Status.NO_CORRECT_OPTION; else -> Status.VERIFIED }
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
