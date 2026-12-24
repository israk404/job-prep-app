package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupInfo(val version: Int, val time: Long, val questions: Int, val exams: Int)

class BadBackup(message: String) : Exception(message)

/** Writes everything except keys and photos into one small file, and reads it back. */
class Backup(private val store: Store) {
    private val db = store.db

    companion object {
        private const val FORMAT = 2
        /** Columns of the first format, whose files do not name them. */
        private val FIRST = linkedMapOf(
            "exam" to "id,name,post,year,date,minutes,marks,named,created",
            "batch" to "id,created,grouped",
            "file" to "id,sha,name,kind,pages,created",
            "page" to "id,batch_id,file_id,no,part,mode,text,whole,images,state,problem,heading,book,book_page,created",
            "question" to "id,kind,text,options,answer,printed,status,note,explanation,source,old_explanation,subject,topic,picture,doubt,checked,similar_to,page_id,created",
            "seen" to "question_id,exam_id,page_id,number",
            "vote" to "question_id,role,model,option,reason",
            "usage" to "id,time,provider,model,purpose,input,output,cost",
            "setting" to "name,value"
        )
        private val TABLES = LinkedHashMap(FIRST).also {
            it["page"] = FIRST["page"] + ",lines"
            it["question"] = FIRST["question"] + ",review,reviewed,place,more"
            it["card"] = "question_id,stability,difficulty,due,last,first,reps,lapses,hold"
            it["answer"] = "id,question_id,time,day,mode,chosen,correct,grade,ms,before"
            it["day"] = "day,complete,pause"
            it["test"] = "id,kind,title,created,day,minutes,negative,finished"
            it["test_item"] = "test_id,position,question_id,options,chosen,flag"
        }
        private val REAL = setOf("cost", "stability", "difficulty", "negative")
        private val WORDS = setOf("name", "post", "date", "sha", "kind", "mode", "text", "state", "problem", "heading", "book", "options", "printed", "status", "note", "explanation", "source", "old_explanation", "subject", "topic", "doubt", "role", "model", "reason", "provider", "purpose", "value", "lines", "place", "more", "before", "title")
    }

    fun save(out: OutputStream): BackupInfo {
        val info = BackupInfo(FORMAT, store.now().toEpochMilli(), db.count("SELECT COUNT(*) FROM question"), db.count("SELECT COUNT(*) FROM exam"))
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("info.json"))
            zip.write(buildJsonObject {
                put("app", "job-prep"); put("format", FORMAT); put("time", info.time); put("questions", info.questions); put("exams", info.exams)
                putJsonObject("columns") { TABLES.forEach { (t, c) -> put(t, c) } }
                putJsonObject("rows") { for (t in TABLES.keys) put(t, db.count("SELECT COUNT(*) FROM $t")) }
            }.toString().toByteArray())
            zip.closeEntry()
            for ((table, list) in TABLES) {
                val columns = list.split(",")
                zip.putNextEntry(ZipEntry("$table.jsonl"))
                var last = -1L
                while (true) {
                    val rows = db.query("SELECT rowid,$list FROM $table WHERE rowid > $last ORDER BY rowid LIMIT 200") { r ->
                        r.long(0) to buildJsonArray {
                            columns.forEachIndexed { i, c -> add(when { r.isNull(i + 1) -> JsonNull; c in WORDS -> JsonPrimitive(r.text(i + 1)); c in REAL -> JsonPrimitive(r.real(i + 1)); else -> JsonPrimitive(r.long(i + 1)) }) }
                        }.toString()
                    }
                    if (rows.isEmpty()) break
                    rows.forEach { zip.write((it.second + "\n").toByteArray()) }
                    last = rows.last().first
                }
                zip.closeEntry()
            }
        }
        return info
    }

    private class Content(val info: BackupInfo, val rows: Map<String, List<JsonArray>>, val columns: Map<String, List<String>>)

    /** Reads the whole file and checks that nothing is missing, before anything is changed. */
    private fun open(input: InputStream): Content {
        var head: JsonObject? = null
        val rows = HashMap<String, List<JsonArray>>()
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val text = zip.readBytes().toString(Charsets.UTF_8)
                    if (e.name == "info.json") head = Json.parseToJsonElement(text).jsonObject
                    else if (e.name.removeSuffix(".jsonl") in TABLES) rows[e.name.removeSuffix(".jsonl")] = text.lineSequence().filter { it.isNotEmpty() }.map { Json.parseToJsonElement(it).jsonArray }.toList()
                }
            }
        } catch (e: Exception) { throw BadBackup("This file is damaged or is not a Job Prep backup.") }
        val h = head
        if (h == null || h["app"].text() != "job-prep") throw BadBackup("This file is not a Job Prep backup.")
        if ((h["format"].int() ?: 0) > FORMAT) throw BadBackup("This backup was made by a newer version of the app. Update the app first.")
        for ((table, n) in h["rows"] as? JsonObject ?: throw BadBackup("This backup is incomplete."))
            if (table in TABLES && rows[table]?.size != n.int()) throw BadBackup("This backup is incomplete.")
        // Only columns this version knows are used, in the order the file has them.
        val columns = (h["columns"] as? JsonObject)?.mapValues { it.value.text().orEmpty() } ?: FIRST
        return Content(BackupInfo(h["format"].int()!!, h["time"].text()!!.toLong(), h["questions"].int() ?: 0, h["exams"].int() ?: 0), rows, columns.mapValues { it.value.split(",") })
    }

    fun check(input: InputStream): BackupInfo = open(input).info

    private fun value(e: JsonElement, column: String): Any? = when { e is JsonNull -> null; column in WORDS -> e.jsonPrimitive.content; column in REAL -> e.jsonPrimitive.double; else -> e.jsonPrimitive.long }

    private fun put(content: Content, table: String, row: JsonArray, change: (String, Any?) -> Any? = { _, v -> v }) {
        val known = TABLES.getValue(table).split(",").toSet()
        val columns = content.columns.getValue(table).withIndex().filter { it.value in known }
        db.run("INSERT OR REPLACE INTO $table(${columns.joinToString(",") { it.value }}) VALUES(${columns.joinToString(",") { "?" }})", *columns.map { (i, c) -> change(c, value(row[i], c)) }.toTypedArray())
    }

    /** Throws away what is on the phone and puts the backup in its place. */
    fun replace(input: InputStream): BackupInfo {
        val c = open(input)
        db.together {
            TABLES.keys.forEach { db.run("DELETE FROM $it") }
            for (t in TABLES.keys) c.rows[t].orEmpty().forEach { put(c, t, it) }
            if (c.info.version < 2) db.run("UPDATE question SET review = 1, reviewed = created WHERE note IN ('You set this answer.', 'You accepted this answer.')")
        }
        return c.info
    }

    /** Adds what the phone does not have yet. Returns how many questions were new. */
    fun merge(input: InputStream): Int {
        val c = open(input)
        fun col(table: String, name: String) = c.columns.getValue(table).indexOf(name)
        fun next(table: String) = (db.one("SELECT COALESCE(MAX(id), 0) FROM $table") { it.long(0) } ?: 0L) + 1
        var fresh = 0
        db.together {
            val exams = HashMap<Long, Long>(); val batches = HashMap<Long, Long>(); val files = HashMap<Long, Long>(); val pages = HashMap<Long, Long>(); val questions = HashMap<Long, Long>()
            val knownFiles = HashSet<Long>()
            for (r in c.rows["exam"].orEmpty()) {
                val h = ExamHeading(r[col("exam", "name")].text().orEmpty(), r[col("exam", "post")].text(), r[col("exam", "year")].int(), null, null, null)
                val same = if (r[col("exam", "named")].int() == 1) store.exams().firstOrNull { it.named && Exams.sameExam(it.heading, h) } else null
                val id = same?.id ?: next("exam").also { n -> put(c, "exam", r) { k, v -> if (k == "id") n else v } }
                exams[r[0].jsonPrimitive.long] = id
            }
            for (r in c.rows["file"].orEmpty()) {
                val same = db.one("SELECT id FROM file WHERE sha = ?", r[col("file", "sha")].text()) { it.long(0) }
                if (same != null) knownFiles += r[0].jsonPrimitive.long
                files[r[0].jsonPrimitive.long] = same ?: next("file").also { n -> put(c, "file", r) { k, v -> if (k == "id") n else v } }
            }
            for (r in c.rows["batch"].orEmpty()) batches[r[0].jsonPrimitive.long] = next("batch").also { n -> put(c, "batch", r) { k, v -> if (k == "id") n else v } }
            for (r in c.rows["page"].orEmpty()) {
                val old = r[0].jsonPrimitive.long; val file = r[col("page", "file_id")].jsonPrimitive.long
                val same = if (file in knownFiles) db.one("SELECT id FROM page WHERE file_id = ? AND no = ? AND part = ?", files[file], r[col("page", "no")].int(), r[col("page", "part")].int()) { it.long(0) } else null
                pages[old] = same ?: next("page").also { n -> put(c, "page", r) { k, v -> when (k) { "id" -> n; "file_id" -> files[v]; "batch_id" -> batches[v]; "images" -> 0L; else -> v } } }
            }
            for (r in c.rows["question"].orEmpty()) {
                val text = r[col("question", "text")].text().orEmpty(); val options = unpack(r[col("question", "options")].text())
                val same = store.finder.find(text, options)?.takeIf { it.second == QuestionMatch.SAME }?.first?.id
                    ?: if (options.isEmpty()) db.one("SELECT id FROM question WHERE text = ?", text) { it.long(0) } else null
                questions[r[0].jsonPrimitive.long] = same ?: next("question").also { n ->
                    put(c, "question", r) { k, v -> when (k) { "id" -> n; "page_id" -> pages[v]; "similar_to" -> questions[v]; else -> v } }
                    store.finder.put(Stored(n, text, options)); fresh++
                }
            }
            for (r in c.rows["seen"].orEmpty()) {
                val q = questions[r[0].jsonPrimitive.long] ?: continue
                val exam = r[1].takeIf { it !is JsonNull }?.let { exams[it.jsonPrimitive.long] }
                if (exam != null && db.count("SELECT COUNT(*) FROM seen WHERE question_id = ? AND exam_id = ?", q, exam) > 0) continue
                put(c, "seen", r) { k, v -> when (k) { "question_id" -> q; "exam_id" -> exam; "page_id" -> pages[v]; else -> v } }
            }
            // Learning progress: where both sides know a question, the side with more practice wins.
            for (r in c.rows["card"].orEmpty()) {
                val q = questions[r[0].jsonPrimitive.long] ?: continue
                val mine = db.one("SELECT reps FROM card WHERE question_id = ?", q) { it.int(0) } ?: -1
                if ((r[col("card", "reps")].int() ?: 0) > mine) put(c, "card", r) { k, v -> if (k == "question_id") q else v }
            }
            for (r in c.rows["answer"].orEmpty()) {
                val q = questions[r[col("answer", "question_id")].jsonPrimitive.long] ?: continue
                if (db.count("SELECT COUNT(*) FROM answer WHERE question_id = ? AND time = ?", q, r[col("answer", "time")].text()) == 0) put(c, "answer", r) { k, v -> when (k) { "id" -> null; "question_id" -> q; else -> v } }
            }
            for (r in c.rows["day"].orEmpty()) if (db.count("SELECT COUNT(*) FROM day WHERE day = ?", r[0].text()) == 0) put(c, "day", r)
            db.run("DELETE FROM batch WHERE id NOT IN (SELECT batch_id FROM page)")
        }
        return fresh
    }
}
