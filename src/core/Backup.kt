package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** [learned]: questions in learning. [days]: days with answers. */
data class BackupInfo(val version: Int, val time: Long, val questions: Int, val exams: Int, val learned: Int = 0, val days: Int = 0)

class BadBackup(message: String) : Exception(message)

/** Writes both databases into one small file, without keys and photos, and reads it back. Inside the file they stay apart. */
class Backup(private val store: Store) {
    private val db = store.db

    companion object {
        private const val FORMAT = 6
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
        private val QUESTIONS = linkedMapOf(
            "exam" to "id,name,post,year,named,created",
            "batch" to "id,created,grouped,makes,way,exam,single,low,high,wish",
            "file" to "id,sha,name,kind,pages,created",
            "leaf" to "file_id,no,state",
            "page" to "id,batch_id,file_id,no,part,mode,text,whole,images,state,problem,heading,created,lines,next,omitted,limits",
            "question" to "id,kind,text,options,answer,printed,status,note,explanation,source,old_explanation,subject,topic,picture,doubt,checked,similar_to,page_id,created,review,reviewed,place,more,changes,fresh,mine,made,form,marks,tip",
            "seen" to "question_id,exam_id,page_id,number",
            "vote" to "question_id,role,model,option,reason,subject,topic,changes"
        )
        private val PROGRESS = linkedMapOf(
            "card" to "question_id,stability,difficulty,due,last,first,reps,lapses,hold",
            "answer" to "id,question_id,time,day,mode,chosen,correct,grade,ms,before",
            "day" to "day,complete,pause",
            "desk" to "day,done,bulk",
            "test" to "id,kind,title,created,day,minutes,negative,finished",
            "test_item" to "test_id,position,question_id,options,chosen,flag",
            "setting" to "name,value",
            "usage" to "id,time,provider,model,purpose,input,output,cost"
        )
        private val TABLES = LinkedHashMap(QUESTIONS).also { it.putAll(PROGRESS) }
        private val REAL = setOf("cost", "stability", "difficulty", "negative")
        private val WORDS = setOf("name", "post", "date", "sha", "kind", "mode", "text", "state", "problem", "heading", "book", "options", "printed", "status", "note", "explanation", "source", "old_explanation", "subject", "topic", "doubt", "role", "model", "reason", "provider", "purpose", "value", "lines", "place", "more", "before", "title", "next", "makes", "way", "exam", "wish", "omitted", "form", "tip")
        /** These say something about this phone, not about the person. */
        private val HERE = setOf("lastBackup", "lastOutside", "lastDrive", "cloud.own", "pop.open", "glance", "notice", "work.on", "work.at")
        /** The phone may know newer AI models than an old backup. */
        private val NEWER = setOf("ai.data", "ai.before")
    }

    private fun isWord(table: String, column: String) = column in WORDS && !(table == "leaf" && column == "state")

    private fun info(version: Int, time: Long) = BackupInfo(version, time, db.count("SELECT COUNT(*) FROM question"), db.count("SELECT COUNT(*) FROM exam"), db.count("SELECT COUNT(*) FROM card"), db.count("SELECT COUNT(DISTINCT day) FROM answer"))

    fun save(out: OutputStream): BackupInfo {
        val info = info(FORMAT, store.now().toEpochMilli())
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("info.json"))
            zip.write(buildJsonObject {
                put("app", "job-prep"); put("format", FORMAT); put("time", info.time); put("questions", info.questions); put("exams", info.exams); put("learned", info.learned); put("days", info.days)
                putJsonObject("columns") { TABLES.forEach { (t, c) -> put(t, c) } }
                putJsonObject("rows") { for (t in TABLES.keys) put(t, db.count("SELECT COUNT(*) FROM $t")) }
            }.toString().toByteArray())
            zip.closeEntry()
            for ((folder, tables) in listOf("questions" to QUESTIONS, "progress" to PROGRESS)) for ((table, list) in tables) {
                val columns = list.split(",")
                zip.putNextEntry(ZipEntry("$folder/$table.jsonl"))
                var last = -1L
                while (true) {
                    val rows = db.query("SELECT rowid,$list FROM $table WHERE rowid > $last ORDER BY rowid LIMIT 200") { r ->
                        r.long(0) to buildJsonArray {
                            columns.forEachIndexed { i, c -> add(when { r.isNull(i + 1) -> JsonNull; isWord(table, c) -> JsonPrimitive(r.text(i + 1)); c in REAL -> JsonPrimitive(r.real(i + 1)); else -> JsonPrimitive(r.long(i + 1)) }) }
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

    /** Rows end with a line break, and there is no other line break in the file. */
    private fun lines(zip: InputStream): Int {
        val part = ByteArray(1 shl 16); var n = 0
        while (true) { val got = zip.read(part); if (got < 0) return n; for (i in 0 until got) if (part[i] == '\n'.code.toByte()) n++ }
    }

    /** Reads the whole file and checks that nothing is missing, before anything is changed. Without [full] the rows are only counted, which is quick. */
    private fun open(input: InputStream, full: Boolean = true): Content {
        var head: JsonObject? = null
        val rows = HashMap<String, List<JsonArray>>(); val counts = HashMap<String, Int>()
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val table = e.name.substringAfterLast('/').removeSuffix(".jsonl")
                    if (e.name == "info.json") head = Json.parseToJsonElement(zip.readBytes().toString(Charsets.UTF_8)).jsonObject
                    else if (table !in TABLES) continue
                    else if (!full && (head?.get("format").int() ?: 0) >= 3) counts[table] = lines(zip)
                    else rows[table] = zip.readBytes().toString(Charsets.UTF_8).lineSequence().filter { it.isNotEmpty() }.map { Json.parseToJsonElement(it).jsonArray }.toList().also { counts[table] = it.size }
                }
            }
        } catch (e: Exception) { throw BadBackup("This file is damaged or is not a Job Prep backup.") }
        val h = head
        if (h == null || h["app"].text() != "job-prep") throw BadBackup("This file is not a Job Prep backup.")
        if ((h["format"].int() ?: 0) > FORMAT) throw BadBackup("This backup was made by a newer version of the app. Update the app first.")
        for ((table, n) in h["rows"] as? JsonObject ?: throw BadBackup("This backup is incomplete."))
            if (table in TABLES && counts[table] != n.int()) throw BadBackup("This backup is incomplete.")
        val columns = ((h["columns"] as? JsonObject)?.mapValues { it.value.text().orEmpty() } ?: FIRST).mapValues { it.value.split(",") }
        val days = h["days"].int() ?: rows["answer"]?.let { all -> val at = columns["answer"]?.indexOf("day") ?: -1; if (at < 0) 0 else all.map { it[at].text() }.toSet().size } ?: 0
        return Content(BackupInfo(h["format"].int()!!, h["time"].text()!!.toLong(), h["questions"].int() ?: 0, h["exams"].int() ?: 0, counts["card"] ?: 0, days), rows, columns)
    }

    fun check(input: InputStream): BackupInfo = open(input, full = false).info

    private fun value(table: String, column: String, e: JsonElement): Any? = when { e is JsonNull -> null; isWord(table, column) -> e.jsonPrimitive.content; column in REAL -> e.jsonPrimitive.double; else -> e.jsonPrimitive.long }

    /** Only columns this version knows are used, in the order the file has them. */
    private fun put(content: Content, table: String, row: JsonArray, change: (String, Any?) -> Any? = { _, v -> v }) {
        val known = TABLES.getValue(table).split(",").toSet()
        val columns = content.columns.getValue(table).withIndex().filter { it.value in known }
        db.run("INSERT OR REPLACE INTO $table(${columns.joinToString(",") { it.value }}) VALUES(${columns.joinToString(",") { "?" }})", *columns.map { (i, c) -> change(c, value(table, c, row[i])) }.toTypedArray())
    }

    /** Puts one part of the backup, or both, in the place of what is on the phone. The other part is not touched. */
    fun replace(input: InputStream, part: Part = Part.BOTH): BackupInfo {
        val c = open(input)
        db.together {
            if (part != Part.PROGRESS) {
                QUESTIONS.keys.forEach { db.run("DELETE FROM $it") }; db.run("DELETE FROM todo")
                for (t in QUESTIONS.keys) c.rows[t].orEmpty().forEach { put(c, t, it) }
                if (c.info.version < 2) db.run("UPDATE question SET review = 1, reviewed = created WHERE note IN ('You set this answer.', 'You accepted this answer.')")
                if (c.info.version < 3) { db.run("UPDATE question SET subject = NULL, topic = NULL WHERE subject = 'other'"); db.run("UPDATE question SET fresh = reviewed WHERE review = 1") }
                // PDFs are not in a backup, so their pages have to be chosen from the file again.
                db.run("UPDATE file SET kept = 0")
            }
            if (part != Part.QUESTIONS) {
                val here = db.query("SELECT name, value FROM setting") { it.text(0)!! to it.text(1) }.let { all -> all.filter { (k, _) -> k in HERE || k in NEWER || (k in Gate.KEPT && all.any { it.first == "rules" }) } }
                val spent = db.query("SELECT time, provider, model, purpose, input, output, cost FROM usage") { listOf(it.long(0), it.text(1), it.text(2), it.text(3), it.long(4), it.long(5), it.real(6)) }
                PROGRESS.keys.forEach { db.run("DELETE FROM $it") }
                for (t in PROGRESS.keys) c.rows[t].orEmpty().forEach { put(c, t, it) }
                HERE.forEach { db.run("DELETE FROM setting WHERE name = ?", it) }
                // The rules of this phone stay, so a backup is no way round them.
                if (here.any { it.first == "rules" }) Gate.KEPT.forEach { db.run("DELETE FROM setting WHERE name = ?", it) }
                here.forEach { (k, v) -> db.run("INSERT OR REPLACE INTO setting(name, value) VALUES(?,?)", k, v) }
                // What was spent on this phone stays counted, so the monthly limit still holds.
                val had = db.query("SELECT time, input, output FROM usage") { listOf(it.long(0), it.long(1), it.long(2)) }.toSet()
                for (u in spent) if (listOf(u[0], u[4], u[5]) !in had) db.run("INSERT INTO usage(time, provider, model, purpose, input, output, cost) VALUES(?,?,?,?,?,?,?)", *u.toTypedArray())
                if (c.info.version < 3) deskFrom(c)
            }
        }
        return c.info
    }

    /** Older backups hold the work at the review desk only as the time each question was reviewed. */
    private fun deskFrom(c: Content) {
        val at = c.columns["question"]?.indexOf("reviewed") ?: -1
        val review = c.columns["question"]?.indexOf("review") ?: -1
        if (at < 0 || review < 0) return
        c.rows["question"].orEmpty().filter { (it[review].int() ?: 0) > 0 }.mapNotNull { it[at].text()?.toLongOrNull() }.groupingBy { Math.floorDiv(it + dayOffset(store.now()), 86_400_000L) }.eachCount()
            .forEach { (day, n) -> db.run("INSERT OR REPLACE INTO desk(day, done) VALUES(?,?)", day, n) }
    }

    /** Adds the questions the phone does not have yet, with what was learned about them. Returns how many were new. */
    fun merge(input: InputStream): Int {
        val c = open(input)
        fun col(table: String, name: String) = c.columns.getValue(table).indexOf(name)
        fun next(table: String) = (db.one("SELECT COALESCE(MAX(id), 0) FROM $table") { it.long(0) } ?: 0L) + 1
        var fresh = 0
        db.together {
            val exams = HashMap<Long, Long>(); val batches = HashMap<Long, Long>(); val files = HashMap<Long, Long>(); val pages = HashMap<Long, Long>(); val questions = HashMap<Long, Long>()
            val knownFiles = HashSet<Long>()
            for (r in c.rows["exam"].orEmpty()) {
                val h = ExamHeading(r[col("exam", "name")].text().orEmpty(), r[col("exam", "post")].text(), r[col("exam", "year")].int())
                val same = if (r[col("exam", "named")].int() == 1) store.exams().firstOrNull { it.named && Exams.sameExam(it.heading, h) } else null
                val id = same?.id ?: next("exam").also { n -> put(c, "exam", r) { k, v -> if (k == "id") n else v } }
                exams[r[0].jsonPrimitive.long] = id
            }
            for (r in c.rows["file"].orEmpty()) {
                val same = db.one("SELECT id FROM file WHERE sha = ?", r[col("file", "sha")].text()) { it.long(0) }
                if (same != null) knownFiles += r[0].jsonPrimitive.long
                files[r[0].jsonPrimitive.long] = same ?: next("file").also { n -> put(c, "file", r) { k, v -> if (k == "id") n else v } }
            }
            for (r in c.rows["leaf"].orEmpty()) files[r[0].jsonPrimitive.long]?.let { f -> if (db.count("SELECT COUNT(*) FROM leaf WHERE file_id = $f AND no = ${r[1].int()}") == 0) put(c, "leaf", r) { k, v -> if (k == "file_id") f else v } }
            for (r in c.rows["batch"].orEmpty()) batches[r[0].jsonPrimitive.long] = next("batch").also { n -> put(c, "batch", r) { k, v -> if (k == "id") n else v } }
            for (r in c.rows["page"].orEmpty()) {
                val old = r[0].jsonPrimitive.long; val file = r[col("page", "file_id")].jsonPrimitive.long
                val same = if (file in knownFiles) db.one("SELECT id FROM page WHERE file_id = ? AND no = ? AND part = ?", files[file], r[col("page", "no")].int(), r[col("page", "part")].int()) { it.long(0) } else null
                pages[old] = same ?: next("page").also { n -> put(c, "page", r) { k, v -> when (k) { "id" -> n; "file_id" -> files[v]; "batch_id" -> batches[v]; "images" -> 0L; else -> v } } }
            }
            for (r in c.rows["question"].orEmpty()) {
                val text = r[col("question", "text")].text().orEmpty(); val options = unpack(r[col("question", "options")].text())
                val old = r[0].jsonPrimitive.long
                val kind = r[col("question", "kind")].text().orEmpty(); val card = kind in Kind.CARDS
                val same = (if (card) null else store.finder.find(text, options, kind == Kind.WRITTEN)?.takeIf { it.second == QuestionMatch.SAME }?.first?.id)
                    ?: if (options.isEmpty() || card) db.one("SELECT id FROM question WHERE kind = ? AND text = ?", kind, text) { it.long(0) } else null
                // A question keeps its number when nobody else has it, so progress restored later still fits.
                val free = db.count("SELECT (SELECT COUNT(*) FROM question WHERE id = $old) + (SELECT COUNT(*) FROM card WHERE question_id = $old) + (SELECT COUNT(*) FROM answer WHERE question_id = $old)") == 0
                questions[old] = same ?: (if (free) old else store.freshId()).also { n ->
                    put(c, "question", r) { k, v -> when (k) { "id" -> n; "page_id" -> pages[v]; "similar_to" -> questions[v]; else -> v } }
                    if (c.info.version < 3) db.run("UPDATE question SET subject = NULL, topic = NULL WHERE id = ? AND subject = 'other'", n)
                    if (!card) store.finder.put(Stored(n, text, options, kind == Kind.WRITTEN)); fresh++
                }
            }
            for (r in c.rows["seen"].orEmpty()) {
                val q = questions[r[0].jsonPrimitive.long] ?: continue
                val exam = r[1].takeIf { it !is JsonNull }?.let { exams[it.jsonPrimitive.long] }
                if (exam != null && db.count("SELECT COUNT(*) FROM seen WHERE question_id = ? AND exam_id = ?", q, exam) > 0) continue
                put(c, "seen", r) { k, v -> when (k) { "question_id" -> q; "exam_id" -> exam; "page_id" -> pages[v]; else -> v } }
            }
            // Where both sides know a question, the side with more practice wins.
            for (r in c.rows["card"].orEmpty()) {
                val q = questions[r[0].jsonPrimitive.long] ?: continue
                val mine = db.one("SELECT reps FROM card WHERE question_id = ?", q) { it.int(0) } ?: -1
                if ((r[col("card", "reps")].int() ?: 0) > mine) put(c, "card", r) { k, v -> if (k == "question_id") q else v }
            }
            for (r in c.rows["answer"].orEmpty()) {
                val q = questions[r[col("answer", "question_id")].jsonPrimitive.long] ?: continue
                if (db.count("SELECT COUNT(*) FROM answer WHERE question_id = ? AND time = ?", q, r[col("answer", "time")].text()) == 0) put(c, "answer", r) { k, v -> when (k) { "id" -> null; "question_id" -> q; else -> v } }
            }
            for (t in listOf("day", "desk")) for (r in c.rows[t].orEmpty()) if (db.count("SELECT COUNT(*) FROM $t WHERE day = ?", r[0].text()) == 0) put(c, t, r)
            db.run("DELETE FROM batch WHERE id NOT IN (SELECT batch_id FROM page)")
        }
        return fresh
    }
}
