package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*

/** The review desk: nothing is learned or tested before the person has approved it here. */
class Desk(private val store: Store, private val files: Files) {
    private val db = store.db

    private companion object {
        const val DIFFER = "q.checked = 1 AND (q.status = 'NEEDS_REVIEW' OR q.doubt LIKE '{%')"
        const val MISSING = "q.status = 'INCOMPLETE'"
        const val READY = "q.checked = 1 AND q.status IN ('VERIFIED', 'AI_ANSWER', 'NO_CORRECT_OPTION') AND (q.doubt IS NULL OR q.doubt NOT LIKE '{%')"
        const val UNCHECKED = "q.checked = 0 AND q.status <> 'INCOMPLETE' AND q.kind = 'mcq'"
        val FILTERS = linkedMapOf("all" to "1 = 1", "differ" to DIFFER, "missing" to MISSING, "ready" to READY, "waiting" to UNCHECKED, "written" to "q.kind = 'written'")
    }

    fun waiting() = db.count("SELECT COUNT(*) FROM question WHERE review = 0")

    /** Which questions wait, in the order they stand on their pages, so the eyes just move down the picture. */
    fun queue(a: JsonObject): JsonElement = buildJsonObject {
        val rejected = a["filter"].text() == "rejected"
        val exam = a["exam"].text()?.toLongOrNull()
        val base = "q.review = ${if (rejected) Store.REJECTED else Store.WAITING}" + if (exam != null) " AND q.id IN (SELECT question_id FROM seen WHERE exam_id = $exam)" else ""
        val filter = FILTERS[a["filter"].text() ?: "all"] ?: "1 = 1"
        putJsonObject("counts") {
            FILTERS.forEach { (k, sql) -> put(k, db.count("SELECT COUNT(*) FROM question q WHERE ${if (rejected) base.replace("review = 2", "review = 0") else base} AND $sql")) }
            put("rejected", db.count("SELECT COUNT(*) FROM question WHERE review = 2"))
        }
        putJsonArray("ids") {
            db.query("SELECT q.id FROM question q WHERE $base AND $filter ORDER BY q.page_id, (SELECT MIN(s.number) FROM seen s WHERE s.question_id = q.id AND s.page_id = q.page_id), q.id LIMIT 5000") { it.long(0) }.forEach { add(it) }
        }
        putJsonArray("exams") {
            db.query("SELECT e.id, e.name, e.post, e.year, e.named, COUNT(DISTINCT q.id) FROM question q JOIN seen s ON s.question_id = q.id JOIN exam e ON e.id = s.exam_id WHERE q.review = 0 GROUP BY e.id ORDER BY e.id DESC") {
                buildJsonObject { put("id", it.long(0)); put("title", if (it.int(4) == 1) title(ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3), null, null, null)) else null); put("count", it.int(5)) }
            }.forEach { add(it) }
        }
    }

    fun title(h: ExamHeading) = listOfNotNull(h.name, h.post, h.year?.toString()?.takeIf { it !in h.name }).joinToString(", ")

    // ---- deciding ----

    private class Before(val row: List<Any?>, val id: Long)
    private val KEEP = listOf("text", "options", "answer", "status", "note", "explanation", "source", "old_explanation", "subject", "topic", "doubt", "checked", "review", "reviewed", "place")
    private val NUMBERS = setOf("answer", "checked", "review", "reviewed")
    private val undo = LinkedHashMap<Long, Before>()
    private var token = 0L

    private fun remember(id: Long): Long {
        val row = db.one("SELECT ${KEEP.joinToString(",")} FROM question WHERE id = ?", id) { r -> KEEP.indices.map { i -> if (r.isNull(i)) null else if (KEEP[i] in NUMBERS) r.long(i) else r.text(i) } } ?: throw Refused("This question no longer exists.")
        undo[++token] = Before(row, id)
        while (undo.size > 30) undo.remove(undo.keys.first())
        return token
    }

    fun undo(t: Long): Long {
        val b = undo.remove(t) ?: throw Refused("This can no longer be undone.")
        db.run("UPDATE question SET ${KEEP.joinToString(",") { "$it = ?" }} WHERE id = ?", *b.row.toTypedArray(), b.id)
        store.question(b.id)?.let { store.finder.put(Stored(it.id, it.text, it.options)) }
        return b.id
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
        val subject = a["subject"].text() ?: q.subject ?: "other"
        val topic = if ("topic" in a) a["topic"].text()?.ifEmpty { null } else if (subject != q.subject) null else q.topic
        val settled = none == (q.status == Status.NO_CORRECT_OPTION) && answer == q.answer && q.status in setOf(Status.VERIFIED, Status.AI_ANSWER, Status.NO_CORRECT_OPTION)
        val status = when { q.kind == "written" || settled -> q.status; !mustAnswer && answer == null && !none -> q.status; none -> Status.NO_CORRECT_OPTION; else -> Status.VERIFIED }
        db.run(
            "UPDATE question SET text = ?, options = ?, answer = ?, status = ?, note = ?, explanation = ?, source = ?, subject = ?, topic = ?, doubt = NULL WHERE id = ?",
            text, options.packed(), answer, status.name, if (settled) q.note else "You chose this answer.", explanation, if (explanation != q.explanation) "user" else q.source, subject, topic, q.id
        )
        store.finder.put(Stored(q.id, text, options))
    }

    fun approve(a: JsonObject, id: Long): JsonElement {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        val t = remember(id)
        try {
            db.together { write(q, a, true); db.run("UPDATE question SET review = 1, reviewed = ?, checked = 1, reread = 0 WHERE id = ?", store.now().toEpochMilli(), id) }
        } catch (e: Refused) { undo.remove(t); throw e }
        return done(t)
    }

    /** Keeps edits without approving yet. */
    fun save(a: JsonObject, id: Long) { store.question(id)?.let { q -> db.together { write(q, a, false) } } }

    fun reject(ids: List<Long>): JsonElement {
        var t = 0L
        for (id in ids) { t = remember(id); db.run("UPDATE question SET review = 2, reviewed = ?, reread = 0 WHERE id = ?", store.now().toEpochMilli(), id) }
        return done(if (ids.size == 1) t else null)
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
        if (text != null) db.run("UPDATE page SET text = ?, whole = 1 WHERE id = ? AND whole = 0", text, page)
        store.locate(page)
    }
}
