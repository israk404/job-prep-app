package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*
import java.util.Base64

/** PDFs in work: which of their pages are done, and a copy of each file, so the next pages are one tap away. */
class Papers(private val store: Store, private val files: Files) {
    private val db = store.db

    companion object {
        const val LEFT_OUT = 1
        const val EMPTY = 2
        fun name(id: Long) = "$id.pdf"
    }

    /** One letter for each page: - not touched, w waits for a choice, q in the queue, f failed, d done, o left out, e empty. */
    fun marks(id: Long, pages: Int): CharArray {
        val out = CharArray(pages) { '-' }
        db.query("SELECT no, state FROM leaf WHERE file_id = ?", id) { it.int(0) to it.int(1) }.forEach { (no, s) -> if (no in 1..pages) out[no - 1] = if (s == EMPTY) 'e' else 'o' }
        val order = "dfqw"    // when a page has two parts, the one with more left to do decides
        db.query("SELECT no, state FROM page WHERE file_id = ?", id) { it.int(0) to it.text(1)!! }.forEach { (no, s) ->
            val m = when (s) { "wait" -> 'w'; "queue", "new" -> 'q'; "fail" -> 'f'; else -> 'd' }
            if (no in 1..pages && order.indexOf(m) > order.indexOf(out[no - 1])) out[no - 1] = m
        }
        db.query("SELECT no, problem IS NULL FROM todo WHERE file_id = ?", id) { it.int(0) to it.int(1) }.forEach { (no, open) -> if (no in 1..pages) out[no - 1] = if (open == 1) 'q' else 'f' }
        return out
    }

    private class Paper(val id: Long, val name: String, val pages: Int, val created: Long, val kept: Boolean)
    private fun papers(where: String = "1 = 1"): List<Paper> = db.query("SELECT id, name, pages, created, kept FROM file WHERE kind = 'pdf' AND $where ORDER BY id DESC") { Paper(it.long(0), it.text(1)!!, it.int(2), it.long(3), it.int(4) == 1) }

    private fun show(p: Paper): JsonObject = buildJsonObject {
        val m = marks(p.id, p.pages); val left = m.count { it == '-' }
        put("id", p.id); put("name", p.name); put("pages", p.pages); put("time", p.created); put("kept", p.kept); put("marks", String(m)); put("left", left); put("done", m.count { it in "doe" })
        put("questions", db.count("SELECT COUNT(DISTINCT s.question_id) FROM seen s JOIN page p ON p.id = s.page_id WHERE p.file_id = ${p.id}"))
        // How many questions a page usually holds: in this file, else in everything read so far.
        fun perPage(where: String) = db.one("SELECT COUNT(*) * 1.0 / COUNT(DISTINCT p.file_id || '-' || p.no), COUNT(DISTINCT p.id) FROM page p JOIN seen s ON s.page_id = p.id WHERE p.state = 'done' AND $where") { if (it.int(1) >= 3) it.real(0) else null }
        put("perPage", perPage("p.file_id = ${p.id}"))
        // What the person chose for the last pages of this file is a good start for the next ones.
        db.one("SELECT MAX(b) FROM (SELECT MAX(batch_id) AS b FROM page WHERE file_id = ${p.id} UNION SELECT MAX(batch_id) FROM todo WHERE file_id = ${p.id})") { if (it.isNull(0)) null else it.long(0) }?.let(store::batch)?.let { b ->
            putJsonObject("last") { putJsonArray("makes") { b.makes.forEach { add(it) } }; put("way", b.way); b.exam?.let { e -> putJsonObject("exam") { put("name", listOfNotNull(e.name, e.post).joinToString(", ")); put("year", e.year) } }; put("single", b.single); put("wish", b.wish) }
        }
    }

    /** Finds a PDF by its content, or notes a new one. */
    fun open(a: JsonObject): JsonElement {
        val sha = a["sha"].text() ?: throw Refused("Missing sha.")
        val had = db.one("SELECT id FROM file WHERE sha = ? AND kind = 'pdf' ORDER BY id LIMIT 1", sha) { it.long(0) }
        val id = had ?: db.insert("INSERT INTO file(sha, name, kind, pages, created) VALUES(?,?,'pdf',?,?)", sha, a["name"].text() ?: "PDF", a["pages"].int() ?: throw Refused("Missing pages."), store.now().toEpochMilli())
        return JsonObject(show(papers("id = $id").first()) + ("known" to JsonPrimitive(had != null)))
    }

    fun info(id: Long): JsonElement = papers("id = $id").firstOrNull()?.let(::show) ?: throw Refused("This PDF is no longer in the app.")

    /** Takes the copy of a PDF or a photo in pieces. */
    fun keep(a: JsonObject): JsonElement {
        val id = a["id"].text()?.toLongOrNull() ?: throw Refused("Missing id."); val at = a["at"].text()?.toLongOrNull() ?: 0L
        val bytes = Base64.getDecoder().decode(a["data"].text() ?: throw Refused("Missing data."))
        val pdf = db.one("SELECT kind FROM file WHERE id = ?", id) { it.text(0) } == "pdf"
        val to = if (pdf) name(id) else Prep.original(id)
        files.append(to, at, bytes)
        if (a["last"].yes()) {
            if (files.size(to) != at + bytes.size) throw Refused("The copy of the file is not complete.")
            if (pdf) db.run("UPDATE file SET kept = 1 WHERE id = ?", id)
        }
        return JsonNull
    }

    /** PDFs with pages left. Copies that are no longer needed are thrown away here. */
    fun list(): JsonElement {
        tidy()
        return buildJsonArray { papers().forEach { p -> val s = show(p); if (s["left"].int()!! > 0) add(s) } }
    }

    /** The PDF that was worked on last, if it has pages left. */
    fun next(): JsonElement? {
        val file = db.one("SELECT file_id FROM page ORDER BY id DESC LIMIT 1") { it.long(0) } ?: return null
        val p = papers("id = $file").firstOrNull() ?: return null
        val left = marks(p.id, p.pages).count { it == '-' }
        return if (left == 0) null else buildJsonObject { put("id", p.id); put("name", p.name.removeSuffix(".pdf")); put("left", left) }
    }

    fun tidy() = papers("kept = 1").filter { p -> marks(p.id, p.pages).none { it == '-' } }.forEach(::release)

    /** Throws the copy away, unless the phone still works with it. */
    private fun release(p: Paper) {
        if (db.count("SELECT COUNT(*) FROM todo WHERE file_id = ${p.id} AND problem IS NULL") > 0) return
        files.delete(name(p.id)); db.run("UPDATE file SET kept = 0 WHERE id = ?", p.id)
    }

    /** The person does not want the other pages. What was read from the PDF stays. */
    fun forget(id: Long) {
        val p = papers("id = $id").firstOrNull() ?: return
        db.together {
            marks(id, p.pages).forEachIndexed { i, m -> if (m == '-') leaf(id, i + 1, LEFT_OUT) }
            release(p)
            if (db.count("SELECT COUNT(*) FROM page WHERE file_id = $id") + db.count("SELECT COUNT(*) FROM todo WHERE file_id = $id") == 0) { db.run("DELETE FROM leaf WHERE file_id = ?", id); db.run("DELETE FROM file WHERE id = ?", id) }
        }
    }

    fun leaf(file: Long, no: Int, state: Int) = db.run("INSERT OR REPLACE INTO leaf(file_id, no, state) VALUES(?,?,?)", file, no, state)
}
