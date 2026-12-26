package com.israk.jobprep.core

import kotlinx.serialization.json.*

/**
 * Pages the phone still has to get ready by itself: cutting them, reading them offline, comparing them with the bank. This happens in a web page:
 * one that nobody sees and that works on while the app is closed, or the open app when that one does not answer. Only one of them works at a time.
 */
class Prep(private val store: Store, private val files: Files, private val pdfs: Files, private val papers: Papers, private val planner: Planner, private val wanted: () -> Boolean, private val ready: () -> Unit) {
    private val db = store.db

    companion object {
        /** After this long without a sign of life another helper may take over. */
        const val LEASE = 90_000L
        /** A page that made the helper stop this often is given up. */
        private const val TRIES = 3
        fun original(file: Long) = "$file.img"
    }

    /** Pages to go. Kept here, so asking for it costs nothing. */
    @Volatile var left = 0; private set
    @Volatile private var helper: String? = null
    @Volatile private var beat = 0L

    init { count() }

    fun count() { left = db.count("SELECT COUNT(*) FROM todo WHERE problem IS NULL") }
    fun failed() = db.count("SELECT COUNT(*) FROM todo WHERE problem IS NOT NULL")
    /** Milliseconds since a helper was last heard of. */
    fun silence(): Long = System.currentTimeMillis() - beat
    val alive get() = helper != null && silence() < LEASE

    private class Todo(val id: Long, val batch: Long, val file: Long, val no: Int, val tries: Int)
    private fun todo(where: String, vararg args: Any?) = db.query("SELECT id, batch_id, file_id, no, tries FROM todo WHERE $where", *args) { Todo(it.long(0), it.long(1), it.long(2), it.int(3), it.int(4)) }.firstOrNull()

    /** Puts pages on the list. A page that is on it already gets the newer wish. */
    fun add(batch: Long, file: Long, pages: List<Int>) = db.together {
        for (no in pages.distinct()) {
            todo("file_id = ? AND no = ?", file, no)?.let(::undo)
            db.run("INSERT OR REPLACE INTO todo(batch_id, file_id, no, created) VALUES(?,?,?,?)", batch, file, no, store.now().toEpochMilli())
        }
        count()
    }

    /** The next page for the helper [me], {"busy": true} while another one is at work, or null when there is nothing to do. */
    @Synchronized fun next(me: String): JsonElement {
        if (helper != null && helper != me && silence() < LEASE) return buildJsonObject { put("busy", true) }
        while (true) {
            val t = if (wanted()) todo("problem IS NULL ORDER BY id LIMIT 1") else null
            if (t == null) { helper = null; count(); return JsonNull }
            helper = me; beat = System.currentTimeMillis()
            val f = db.one("SELECT name, kind FROM file WHERE id = ?", t.file) { it.text(0)!! to it.text(1)!! }
            val source = if (f?.second == "pdf") Papers.name(t.file) else original(t.file)
            if (f == null || pdfs.size(source) == 0L) { fail(t.id, "The file is no longer in the app. Choose it again."); continue }
            if (t.tries >= TRIES) { fail(t.id, "The phone stopped several times while it worked on this page."); continue }
            undo(t)
            db.run("UPDATE todo SET tries = tries + 1 WHERE id = ?", t.id)
            return buildJsonObject { put("id", t.id); put("batch", t.batch); put("file", t.file); put("no", t.no); put("kind", f.second); put("name", f.first); put("source", source); if (db.one("SELECT makes FROM batch WHERE id = ?", t.batch) { it.text(0) } == Kind.WORD) put("together", true) }
        }
    }

    /** The helper of this kind is known to be gone, so the next one need not wait. */
    fun release(kind: String) { if (helper?.startsWith(kind) == true) helper = null }

    fun alive(me: String) { if (helper == me) beat = System.currentTimeMillis() }

    /** Throws away what an interrupted try left behind. */
    private fun undo(t: Todo) = store.pages("batch_id = ? AND file_id = ? AND no = ? AND state = 'new'", t.batch, t.file, t.no).forEach(::drop)
    private fun drop(p: Page) { repeat(p.images) { files.delete(picture(p.id, it)) }; db.run("DELETE FROM page WHERE id = ?", p.id) }

    /** A page is ready: from here on the AI may read it, or it waits because the bank has it already. */
    fun done(id: Long) {
        val t = todo("id = ?", id) ?: return
        val states = store.pages("batch_id = ? AND file_id = ? AND no = ? AND state = 'new'", t.batch, t.file, t.no).map { it to planner.judge(it) }
        db.together {
            for ((p, s) in states) db.run("UPDATE page SET state = ? WHERE id = ?", s, p.id)
            db.run("DELETE FROM todo WHERE id = ?", id)
        }
        after(t.file)
    }

    fun fail(id: Long, why: String) {
        val t = todo("id = ?", id) ?: return
        db.together { undo(t); db.run("UPDATE todo SET problem = ? WHERE id = ?", why.take(300), id) }
        count(); ready()
    }

    /** The original of a photo is only needed until it was cut. */
    private fun after(file: Long) {
        if (db.count("SELECT COUNT(*) FROM todo WHERE file_id = $file") == 0) store.wantAgain(file, false)
        if (db.count("SELECT COUNT(*) FROM todo WHERE file_id = $file") == 0 && db.one("SELECT kind FROM file WHERE id = ?", file) { it.text(0) } != "pdf") pdfs.delete(original(file))
        count(); ready()
    }

    fun problems() = buildJsonArray {
        db.query("SELECT t.id, f.name, f.kind, t.no, t.problem FROM todo t LEFT JOIN file f ON f.id = t.file_id WHERE t.problem IS NOT NULL ORDER BY t.id") { r ->
            buildJsonObject { put("id", r.long(0)); put("name", r.text(1)); if (r.text(2) == "pdf") put("no", r.int(3)); put("problem", r.text(4)) }
        }.forEach { add(it) }
    }

    fun retry() { db.run("UPDATE todo SET problem = NULL, tries = 0 WHERE problem IS NOT NULL"); count() }

    /** Takes pages off the list, all those with a problem or everything that is left. */
    fun drop(all: Boolean) {
        val list = db.query("SELECT id, batch_id, file_id, no, tries FROM todo" + if (all) "" else " WHERE problem IS NOT NULL") { Todo(it.long(0), it.long(1), it.long(2), it.int(3), it.int(4)) }
        db.together { for (t in list) { undo(t); db.run("DELETE FROM todo WHERE id = ?", t.id) } }
        list.map { it.file }.distinct().forEach(::after)
        db.run("DELETE FROM batch WHERE id NOT IN (SELECT batch_id FROM page) AND id NOT IN (SELECT batch_id FROM todo)")
    }

    /** Clears what nobody needs any more: half cut pages without a task, and photos that were chosen but never started. */
    fun tidy() {
        store.pages("state = 'new' AND NOT EXISTS (SELECT 1 FROM todo t WHERE t.batch_id = page.batch_id AND t.file_id = page.file_id AND t.no = page.no)").forEach(::drop)
        val old = store.now().toEpochMilli() - 86_400_000L
        for (f in db.query("SELECT id FROM file WHERE kind = 'image' AND created < $old AND NOT EXISTS (SELECT 1 FROM page p WHERE p.file_id = file.id) AND NOT EXISTS (SELECT 1 FROM todo t WHERE t.file_id = file.id)") { it.long(0) }) { pdfs.delete(original(f)); db.run("DELETE FROM file WHERE id = ?", f) }
        count()
    }
}
