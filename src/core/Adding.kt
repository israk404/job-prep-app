package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*
import java.security.MessageDigest

/** Turns the person's choices into work: which pages or text, what they become, and which exam they belong to. */
class Adding(private val store: Store, private val ai: Ai, private val prep: Prep) {
    private val db = store.db
    private val time get() = store.now().toEpochMilli()

    private companion object {
        /** Letters of a text that go to the AI at once. */
        const val PART = 5000
        const val MOST = 80_000
        /** Letters of questions that become notes together, and how many questions are taken at once. */
        const val FACTS = 4200
        const val AT_ONCE = 60
        const val FEW = 3
    }

    private fun needKey() { if (ai.model(Role.READ) == null) throw AiTrouble(Trouble.NO_KEY, "Add an AI key in Settings first.") }

    private fun batch(a: JsonObject): Long {
        val makes = (a["makes"] as? JsonArray).orEmpty().mapNotNull { it.text() }.filter { it in Kind.ALL }.distinct().ifEmpty { throw Refused("Choose what it shall become.") }
        val e = a["exam"] as? JsonObject
        val exam = e?.get("id").text()?.toLongOrNull()?.let { id -> store.exams().firstOrNull { it.id == id }?.heading } ?: e?.let(Reading::heading)
        val way = when (a["way"].text()) { Batch.ONE -> Batch.ONE; Batch.NONE -> Batch.NONE; else -> Batch.FIND }
        if (way == Batch.ONE && exam == null) throw Refused("Write or choose the exam first.")
        val ends = listOf(a["low"].int(), a["high"].int()).map { it?.takeIf { n -> n > 0 } }
        val (low, high) = if (ends[0] != null && ends[1] != null && ends[0]!! > ends[1]!!) ends.reversed() else ends
        return db.insert("INSERT INTO batch(created, makes, way, exam, single, low, high, wish) VALUES(?,?,?,?,?,?,?,?)", time, makes.joinToString(","), way,
            exam?.takeIf { way == Batch.ONE }?.let { buildJsonObject { put("name", it.name); put("post", it.post); put("year", it.year) }.toString() }, if (a["single"].yes()) 1 else 0, low, high, a["wish"].text()?.trim()?.take(1000)?.ifEmpty { null })
    }

    /** Photos and PDF pages: {"items": [{"file": 3, "pages": [1, 2], "anyway": false}], "makes": ["mcq"], "way": "one", "exam": {"name": "", "year": 2024}, "single": true, "low": 1, "high": 100, "wish": ""}. */
    fun pages(a: JsonObject): JsonElement = db.together {
        needKey()
        val items = (a["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { i -> i["file"].text()?.toLongOrNull()?.let { it to ((i["pages"] as? JsonArray)?.mapNotNull { n -> n.int() } ?: listOf(1)) } }.filter { it.second.isNotEmpty() }
        if (items.isEmpty()) throw Refused("Choose some pages first.")
        val b = batch(a)
        items.forEach { (file, pages) -> prep.add(b, file, pages) }
        (a["items"] as JsonArray).forEach { i -> (i as? JsonObject)?.takeIf { it["anyway"].yes() }?.get("file").text()?.toLongOrNull()?.let { store.wantAgain(it, true) } }
        buildJsonObject { put("batch", b); put("pages", items.sumOf { it.second.size }) }
    }

    private fun mark(s: String) = "text-" + MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** A text the person wrote, pasted or shared. The same text for the same purpose is taken only once, unless "anyway" is set. */
    fun text(a: JsonObject): JsonElement {
        val text = a["text"].text().orEmpty().replace("\r\n", "\n").replace('\r', '\n').replace(Regex("[ \\t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
        if (BanglaText.letterCount(text) < 2) throw Refused("Write or paste something first.")
        if (text.length > MOST) throw Refused("This text is too long for one go. Add it in smaller parts.")
        needKey()
        val sha = mark((a["makes"] as? JsonArray).orEmpty().mapNotNull { it.text() }.sorted().joinToString(",") + "\n" + text)
        if (!a["anyway"].yes()) db.one("SELECT created FROM file WHERE sha = ? AND EXISTS (SELECT 1 FROM page p WHERE p.file_id = file.id) ORDER BY id DESC LIMIT 1", sha) { it.long(0) }?.let { return buildJsonObject { put("had", it) } }
        return db.together {
            val parts = split(text); val b = batch(if ("way" in a) a else JsonObject(a + ("way" to JsonPrimitive(Batch.NONE))))
            val file = db.insert("INSERT INTO file(sha, name, kind, pages, created) VALUES(?,?,'text',?,?)", sha, text.lineSequence().first().take(60), parts.size, time)
            parts.forEachIndexed { i, t -> db.run("INSERT INTO page(batch_id, file_id, no, part, mode, text, whole, images, state, created) VALUES(?,?,?,0,'typed',?,1,0,'queue',?)", b, file, i + 1, t, time) }
            buildJsonObject { put("batch", b); put("pages", parts.size) }
        }
    }

    /** Cuts a long text between paragraphs, or between lines where a paragraph is too long. */
    private fun split(text: String): List<String> {
        val out = mutableListOf(StringBuilder())
        fun put(piece: String, between: String) {
            if (out.last().isNotEmpty() && out.last().length + piece.length > PART) out += StringBuilder()
            if (out.last().isNotEmpty()) out.last().append(between)
            out.last().append(piece)
        }
        for (p in text.split("\n\n")) if (p.length <= PART) put(p, "\n\n") else p.split("\n").forEachIndexed { i, l -> l.chunked(PART).forEach { put(it, if (i == 0) "\n\n" else "\n") } }
        return out.map { it.toString() }
    }

    // ---- notes from questions ----

    private fun written(q: Question): String {
        val bangla = q.text.any { it in '\u0980'..'\u09FF' }
        fun line(bn: String, en: String, s: String?) = s?.trim()?.ifEmpty { null }?.let { (if (bangla) bn else en) + ": " + it }
        return listOfNotNull(line("প্রশ্ন", "Question", q.text), line("উত্তর", "Answer", q.answer?.let(q.options::getOrNull)), line("ব্যাখ্যা", "Explanation", q.explanation)).joinToString("\n")
    }

    /** Questions whose facts become notes or word cards. The page remembers which ones they were and where the notes belong, so nothing is taken twice. */
    private fun facts(questions: List<Question>, subject: String?, topic: String?, name: String, kind: String = Kind.NOTE): JsonElement {
        needKey()
        val parts = mutableListOf<Pair<MutableList<Long>, StringBuilder>>()
        for (q in questions) {
            val t = written(q)
            if (parts.isEmpty() || parts.last().second.length + t.length > FACTS) parts += mutableListOf<Long>() to StringBuilder()
            parts.last().let { (ids, text) -> ids += q.id; if (text.isNotEmpty()) text.append("\n\n"); text.append(t) }
        }
        return db.together {
            val b = batch(buildJsonObject { putJsonArray("makes") { add(kind) }; put("way", Batch.NONE) })
            val file = db.insert("INSERT INTO file(sha, name, kind, pages, created) VALUES(?,?,'text',?,?)", mark("facts\n" + questions.joinToString(",") { "${it.id}" }), name.take(60), parts.size, time)
            parts.forEachIndexed { i, (ids, text) ->
                val about = buildJsonObject { putJsonArray("from") { ids.forEach { add(it) } }; put("subject", subject); put("topic", topic) }
                db.run("INSERT INTO page(batch_id, file_id, no, part, mode, text, whole, images, state, created, heading) VALUES(?,?,?,0,'typed',?,1,0,'queue',?,?)", b, file, i + 1, text.toString(), time, about.toString())
            }
            buildJsonObject { put("batch", b); put("pages", parts.size); put("questions", questions.size) }
        }
    }

    /** Questions that are in a note already, or whose note is being made. A note the person rejected does not count. */
    private fun used(): Set<Long> = db.query("SELECT p.heading FROM page p WHERE p.mode = 'typed' AND p.heading IS NOT NULL AND (p.state IN ('queue', 'fail') OR EXISTS (SELECT 1 FROM seen s JOIN question q ON q.id = s.question_id WHERE s.page_id = p.id AND q.review <> 2))") { it.text(0)!! }
        .flatMap { ((Reading.jsonIn(it)?.get("from") as? JsonArray).orEmpty()).mapNotNull { n -> n.text()?.toLongOrNull() } }.toSet()

    /** Approved questions of a topic whose facts stand in no note yet, often-asked ones first. */
    fun loose(subject: String, topic: String): List<Long> {
        val all = db.query("SELECT q.id FROM question q WHERE ${Study.USABLE} AND q.picture = 0 AND q.subject = ? AND q.topic = ? ORDER BY (SELECT COUNT(DISTINCT s.exam_id) FROM seen s WHERE s.question_id = q.id) DESC, q.id", subject, topic) { it.long(0) }
        return if (all.isEmpty()) all else used().let { u -> all.filter { it !in u } }
    }

    /** "Save as note" under an answered question. */
    fun fromQuestion(id: Long): JsonElement {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        // Until 0.4 the note was only known by the text it was made from.
        val before = mark(Kind.NOTE + "\n" + written(q))
        if (id in used() || db.count("SELECT COUNT(*) FROM file f WHERE f.sha = ? AND EXISTS (SELECT 1 FROM page p JOIN question n ON n.page_id = p.id WHERE p.file_id = f.id AND n.review <> 2)", before) > 0) return buildJsonObject { put("had", true) }
        return facts(listOf(q), q.subject, q.topic, q.text)
    }

    /** "Make notes" on the page of a topic. */
    fun fromTopic(subject: String, topic: String): JsonElement {
        val list = loose(subject, topic).take(AT_ONCE).mapNotNull(store::question)
        if (list.size < FEW) throw Refused("Every fact of this topic is in a note already.")
        return facts(list, subject, topic, topic, if (topic in Subjects.WORDS) Kind.WORD else Kind.NOTE)
    }

    // ---- what was left out ----

    /** Questions that stand on a page and were not taken, page by page. */
    fun omitted(): JsonElement = buildJsonArray {
        db.query("SELECT p.id, p.omitted, f.name, f.kind, p.no FROM page p LEFT JOIN file f ON f.id = p.file_id WHERE p.omitted IS NOT NULL AND p.omitted <> '[]' AND p.state = 'done' ORDER BY p.batch_id DESC, p.file_id, p.no, p.part LIMIT 300") { r ->
            val what = Json.parseToJsonElement(r.text(1)!!)
            Triple(r.long(0), group(what), buildJsonObject { put("id", r.long(0)); put("what", what); put("name", r.text(2)); if (r.text(3) == "pdf") put("no", r.int(4)) })
        }.forEach { (_, with, o) -> add(if (with.isEmpty()) o else JsonObject(o + ("to" to JsonPrimitive(db.count("SELECT MAX(no) FROM page WHERE id IN (${with.joinToString(",")})"))))) }
    }

    /** The pages that were read together with this one. */
    private fun group(what: JsonElement): List<Long> = (what as? JsonArray).orEmpty().flatMap { ((it as? JsonObject)?.get("with") as? JsonArray).orEmpty().mapNotNull { n -> n.text()?.toLongOrNull() } }.distinct()

    fun omittedPages() = db.count("SELECT COUNT(*) FROM page WHERE omitted IS NOT NULL AND omitted <> '[]' AND state = 'done'")

    /** Reads these pages once more without any limits. What is in the bank already is not added twice. */
    fun bringBack(ids: List<Long>): JsonElement = db.together {
        val all = ids.flatMap { id -> listOf(id) + db.one("SELECT omitted FROM page WHERE id = ?", id) { it.text(0) }?.let { group(Json.parseToJsonElement(it)) }.orEmpty() }.distinct()
        for (id in all) { db.run("UPDATE page SET state = 'queue', limits = 0, omitted = NULL WHERE id = ? AND state = 'done'", id); db.run("UPDATE batch SET grouped = 0 WHERE id = (SELECT batch_id FROM page WHERE id = ?)", id) }
        JsonNull
    }

    /** The person does not want them. An empty list still tells that this page was not taken as a whole. */
    fun dismiss(ids: List<Long>): JsonElement { db.together { ids.forEach { db.run("UPDATE page SET omitted = '[]' WHERE id = ?", it) } }; return JsonNull }
}
