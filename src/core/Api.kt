package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*
import java.util.Base64

class Refused(message: String) : Exception(message)

/** Everything the screens can ask for. Screens send a name and JSON, and get JSON back. */
class Api(val store: Store, private val ai: Ai, private val keys: KeyBox, private val files: Files, val keeper: Keeper, private val busy: (Boolean) -> Unit = {}) {
    private val db = store.db
    val job = Job(store, ai, files)

    fun call(name: String, a: JsonObject): JsonElement = when (name) {
        "home" -> home()
        "known" -> known(a)
        "cut" -> cut(a)
        "usable" -> JsonPrimitive(BanglaText.usablePdfText(a.str("text")))
        "file" -> JsonPrimitive(db.insert("INSERT INTO file(sha, name, kind, pages, created) VALUES(?,?,?,?,?)", a.str("sha"), a.str("name"), a.str("kind"), a.num("pages"), time))
        "batch" -> JsonPrimitive(db.insert("INSERT INTO batch(created) VALUES(?)", time))
        "page" -> page(a)
        "plan" -> plan()
        "decide" -> decide(a)
        "drop" -> { drop(); JsonNull }
        "start" -> { busy(true); job.start { runCatching { keeper.save() }; busy(false) }; status() }
        "pause" -> { job.pause(); status() }
        "retry" -> { db.run("UPDATE page SET state = 'queue', problem = NULL WHERE state = 'fail'"); db.run("UPDATE batch SET grouped = 0 WHERE id IN (SELECT batch_id FROM page WHERE state = 'queue')"); JsonNull }
        "status" -> status()
        "folders" -> folders()
        "list" -> list(a)
        "question" -> question(a.id()) ?: throw Refused("This question no longer exists.")
        "save" -> save(a)
        "accept" -> { accept(a.id(), a["second"].yes()); JsonNull }
        "delete" -> { store.delete(a.id()); JsonNull }
        "review" -> review()
        "nameExam" -> nameExam(a)
        "settings" -> settings()
        "set" -> { setOne(a); settings() }
        "importKeys" -> importKeys(a.str("text"))
        "setKey" -> { if (a.str("provider") !in Ai.PROVIDERS) throw Refused("Unknown provider."); keys.set(a.str("provider"), a["key"].text()?.trim()?.ifEmpty { null }); settings() }
        "backups" -> buildJsonArray { keeper.list().forEach { addJsonObject { put("name", it.name); put("time", it.time.toEpochMilli()); put("questions", it.questions) } } }
        "backupNow" -> JsonPrimitive(keeper.save())
        "backupDue" -> JsonPrimitive(if (job.progress.running) null else keeper.saveIfDue())
        "offer" -> info(keeper.offer(Base64.getDecoder().decode(a.str("data"))))
        "offerOwn" -> info(keeper.offerOwn(a.str("name")))
        "restore" -> { if (job.progress.running) throw Refused("Pause the import first."); prints.clear(); questionPrints.clear(); JsonPrimitive(keeper.restore(a["merge"].yes())) }
        "testKey" -> testKey(a.str("provider"))
        else -> throw Refused("Unknown request: $name")
    }

    fun info(i: BackupInfo) = buildJsonObject { put("time", i.time); put("questions", i.questions); put("exams", i.exams) }

    /** The same as [call], with text in and out, and problems turned into a message. */
    fun answer(name: String, args: String): String = try {
        buildJsonObject { put("ok", call(name, if (args.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(args).jsonObject)) }.toString()
    } catch (e: Exception) {
        val known = e is Refused || e is AiTrouble || e is BadBackup
        buildJsonObject { put("error", if (known) e.message else "Something went wrong: ${e.javaClass.simpleName} ${e.message.orEmpty()}") }.toString()
    }

    private val time get() = store.now().toEpochMilli()
    private fun JsonObject.str(k: String) = this[k].text() ?: throw Refused("Missing $k.")
    private fun JsonObject.num(k: String) = this[k].int() ?: throw Refused("Missing $k.")
    private fun JsonObject.id() = this["id"].text()?.toLongOrNull() ?: throw Refused("Missing id.")

    private fun home() = buildJsonObject {
        put("questions", db.count("SELECT COUNT(*) FROM question"))
        put("exams", db.count("SELECT COUNT(*) FROM exam"))
        put("review", reviewCount())
        putJsonObject("statuses") { db.query("SELECT status, COUNT(*) FROM question WHERE checked = 1 GROUP BY status") { it.text(0)!! to it.int(1) }.forEach { put(it.first, it.second) } }
        put("unchecked", job.waitingChecks())
        put("queued", job.waitingPages())
        put("undecided", db.count("SELECT COUNT(*) FROM page WHERE state = 'wait'"))
        put("failed", db.count("SELECT COUNT(*) FROM page WHERE state = 'fail'"))
        put("spent", ai.spentThisMonth()); put("limit", ai.monthlyLimit())
        put("hasKey", ai.model(Role.READ) != null)
        put("lastBackup", store.setting("lastBackup")?.toLongOrNull())
        put("job", status())
    }

    // ---- import ----

    private fun known(a: JsonObject): JsonElement = db.one("SELECT f.id, f.name, f.created, (SELECT COUNT(DISTINCT s.question_id) FROM seen s JOIN page p ON p.id = s.page_id WHERE p.file_id = f.id) FROM file f WHERE f.sha = ? AND EXISTS (SELECT 1 FROM page p WHERE p.file_id = f.id AND p.state IN ('queue', 'done')) ORDER BY f.id DESC LIMIT 1", a.str("sha")) {
        buildJsonObject { put("name", it.text(1)); put("time", it.long(2)); put("questions", it.int(3)) }
    } ?: JsonNull

    private fun cut(a: JsonObject): JsonElement {
        val image = GrayImage(a.num("w"), a.num("h"), Base64.getDecoder().decode(a.str("gray")))
        fun box(b: Box) = buildJsonArray { add(b.x0); add(b.y0); add(b.x1); add(b.y1) }
        return buildJsonArray { Layout.cut(image).forEach { c -> addJsonObject { put("page", box(c.page)); put("columns", buildJsonArray { c.columns.forEach { add(box(it)) } }) } } }
    }

    private val prints = java.util.concurrent.ConcurrentHashMap<Long, Set<Int>>()

    private fun page(a: JsonObject): JsonElement {
        val images = (a["images"] as? JsonArray).orEmpty().map { Base64.getDecoder().decode(it.text()!!) }
        val text = a.str("text")
        val file = a.str("file").toLong()
        val id = db.insert(
            "INSERT INTO page(batch_id, file_id, no, part, mode, text, whole, images, state, created) VALUES(?,?,?,?,?,?,?,?,'wait',?)",
            a.str("batch").toLong(), file, a.num("no"), a.num("part"), a.str("mode"), text, if (a["whole"].yes()) 1 else 0, images.size, time
        )
        images.forEachIndexed { i, b -> files.write(picture(id, i), b) }
        return JsonPrimitive(id)
    }

    private val questionPrints = java.util.concurrent.ConcurrentHashMap<Long, IntArray>()

    private fun print(p: Page) = prints.getOrPut(p.id) { Repeats.fingerprint(p.text) }

    private fun likest(p: Page, others: List<Page>): Pair<Page, Double>? = others.map { it to Repeats.pageScore(print(p), print(it)) }.maxByOrNull { it.second }

    /** Stored questions, each with its fingerprint. Kept, because working it out takes a while. */
    private fun storedPrints(): List<Pair<Long, IntArray>> = store.db.query("SELECT id, text, options FROM question") { r ->
        val id = r.long(0)
        id to questionPrints.getOrPut(id) { Repeats.questionPrint(r.text(1)!!, unpack(r.text(2))) ?: IntArray(0) }
    }.filter { it.second.isNotEmpty() }

    private val numbered = Regex("(?m)^[^\\p{L}\\p{N}\\n]{0,3}(?:প্রশ্ন\\s*)?[০-৯0-9]{1,3}\\s*[.।)]")

    /** How many questions the offline reading shows. */
    private fun questionsIn(p: Page): Int = maxOf(1, numbered.findAll(p.text).count(), BanglaText.letterCount(p.text) / 220)

    /** In a large file only about a third of one column is read offline, so the count is scaled up. */
    private fun guessQuestions(p: Page): Int = if (p.whole) questionsIn(p) else Math.round(numbered.findAll(p.text).count() * maxOf(1, p.images) / 0.37).toInt().coerceIn(1, 25)

    /** What was found on the new pages, before any AI is paid. */
    private fun plan(): JsonElement {
        val wait = store.pages("state = 'wait' ORDER BY id")
        val done = store.pages("state IN ('done', 'queue') ORDER BY id")
        val readPrice = ai.model(Role.READ)?.let(Ai::price); val solve = ai.model(Role.FIRST)?.let(Ai::price); val second = ai.model(Role.SECOND)?.let(Ai::price); val look = ai.model(Role.LOOK)?.let(Ai::price)
        val names = HashMap<Long, String>()
        return buildJsonObject {
            putJsonArray("pages") {
                val stored = if (wait.isEmpty()) emptyList() else storedPrints()
                wait.forEachIndexed { i, p ->
                    val here = print(p)
                    val known = if (here.size < 40) emptyList() else stored.filter { Repeats.isOnPage(it.second, here) }.map { it.first }
                    val like = likest(p, done)
                    val verdict = Repeats.judge(like?.second ?: 0.0, known.size, questionsIn(p))
                    // The same page photographed twice in one go.
                    val twin = if (verdict != PageMatch.NEW) null else likest(p, wait.subList(0, i))?.takeIf { it.second >= Repeats.SAME_PAGE }?.first
                    val n = guessQuestions(p)
                    val pictures = p.images * 1120L + 900
                    val cost = (readPrice?.cost(if (p.mode == "text") p.text.length / 2 + 800L else pictures, n * 130L) ?: 0.0) + (look?.cost(pictures, n * 60L)?.takeIf { p.mode != "text" } ?: 0.0) +
                        (solve?.cost(n * 150L, n * 60L) ?: 0.0) * 2 + (second?.cost(n * 90L, n * 50L) ?: 0.0)
                    addJsonObject {
                        put("id", p.id); put("no", p.no); put("part", p.part); put("mode", p.mode); put("images", p.images); put("file", names.getOrPut(p.file) { db.one("SELECT name FROM file WHERE id = ?", p.file) { it.text(0) }.orEmpty() })
                        put("questions", n); put("cost", cost); put("empty", p.whole && p.mode != "text" && BanglaText.letterCount(p.text) < 80)
                        if (verdict != PageMatch.NEW || twin != null) putJsonObject("match") {
                            put("same", twin != null || verdict == PageMatch.SAME); put("twin", twin != null); put("known", known.size)
                            put("where", known.takeIf { it.isNotEmpty() }?.let(::commonExam) ?: like?.first?.let(::where).orEmpty())
                        }
                    }
                }
            }
            putJsonArray("exams") {
                wait.map { it.file }.distinct().forEach { f ->
                    val name = db.one("SELECT name FROM file WHERE id = ?", f) { it.text(0) }.orEmpty()
                    val guess = Exams.fromFileName(name) ?: return@forEach
                    val had = store.exams().firstOrNull { Exams.sameExam(it.heading.copy(year = null), ExamHeading(guess, null, null, null, null, null)) } ?: return@forEach
                    val n = db.count("SELECT COUNT(*) FROM seen WHERE exam_id = ?", had.id)
                    if (n > 0) addJsonObject { put("file", name); put("exam", title(had.heading)); put("questions", n) }
                }
            }
            put("free", readPrice != null && readPrice.input == 0.0)
            put("spent", ai.spentThisMonth()); put("limit", ai.monthlyLimit()); put("hasKey", readPrice != null)
        }
    }

    private fun where(p: Page): String {
        val exam = db.one("SELECT e.name, e.post, e.year FROM seen s JOIN exam e ON e.id = s.exam_id WHERE s.page_id = ? AND e.named = 1 LIMIT 1", p.id) { title(ExamHeading(it.text(0)!!, it.text(1), it.intOrNull(2), null, null, null)) }
        return exam ?: db.one("SELECT name FROM file WHERE id = ?", p.file) { it.text(0) }.orEmpty()
    }

    /** The exam most of these questions came from. */
    private fun commonExam(ids: List<Long>): String? = ids.flatMap { id ->
        db.query("SELECT e.name, e.post, e.year FROM seen s JOIN exam e ON e.id = s.exam_id WHERE s.question_id = ? AND e.named = 1", id) { title(ExamHeading(it.text(0)!!, it.text(1), it.intOrNull(2), null, null, null)) }
    }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    private fun title(h: ExamHeading) = listOfNotNull(h.name, h.post, h.year?.toString()?.takeIf { it !in h.name }).joinToString(", ")

    private fun decide(a: JsonObject): JsonElement = db.together {
        (a["read"] as? JsonArray).orEmpty().forEach { db.run("UPDATE page SET state = 'queue' WHERE id = ? AND state = 'wait'", it.text()?.toLong()) }
        (a["skip"] as? JsonArray).orEmpty().forEach { throwAway(it.text()!!.toLong()) }
        buildJsonObject { put("queued", job.waitingPages()) }
    }

    private fun throwAway(id: Long) {
        store.pages("id = ? AND state = 'wait'", id).firstOrNull()?.let { p ->
            repeat(p.images) { files.delete(picture(id, it)) }
            db.run("DELETE FROM page WHERE id = ?", id)
        }
        db.run("DELETE FROM file WHERE id NOT IN (SELECT file_id FROM page)")
        db.run("DELETE FROM batch WHERE id NOT IN (SELECT batch_id FROM page)")
    }

    private fun drop() = db.together { store.pages("state = 'wait'").forEach { throwAway(it.id) } }

    private fun status() = job.progress.let { p ->
        buildJsonObject {
            put("running", p.running); put("stage", p.stage); put("done", p.done); put("total", p.total); put("message", p.message); put("added", p.added); put("known", p.known)
            put("queued", job.waitingPages()); put("unchecked", job.waitingChecks())
        }
    }

    // ---- bank ----

    private fun folders() = buildJsonObject {
        val counts = db.query("SELECT COALESCE(subject, ''), COALESCE(topic, ''), COUNT(*) FROM question WHERE kind = 'mcq' GROUP BY 1, 2") { Triple(it.text(0)!!, it.text(1)!!, it.int(2)) }
        putJsonArray("subjects") {
            for (s in Subjects.all) {
                val mine = counts.filter { it.first == s.code }
                if (mine.isEmpty()) continue
                addJsonObject { put("code", s.code); put("name", s.name); put("count", mine.sumOf { it.third }); putJsonArray("topics") { mine.sortedByDescending { it.third }.forEach { addJsonObject { put("name", it.second); put("count", it.third) } } } }
            }
        }
        put("unfiled", counts.filter { it.first == "" }.sumOf { it.third })
        put("written", db.count("SELECT COUNT(*) FROM question WHERE kind = 'written'"))
        putJsonArray("exams") {
            db.query("SELECT e.id, e.name, e.post, e.year, e.named, COUNT(s.question_id), MIN(s.number), MAX(s.number) FROM exam e JOIN seen s ON s.exam_id = e.id GROUP BY e.id ORDER BY e.year DESC, e.id DESC") {
                buildJsonObject { put("id", it.long(0)); put("title", title(ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3), null, null, null))); put("named", it.int(4) == 1); put("count", it.int(5)); put("first", it.intOrNull(6)); put("last", it.intOrNull(7)) }
            }.forEach { add(it) }
        }
    }

    private fun list(a: JsonObject): JsonElement {
        val where = mutableListOf("1 = 1"); val args = mutableListOf<Any?>()
        fun need(sql: String, value: Any?) { where += sql; args += value }
        a["subject"].text()?.let { need("COALESCE(q.subject, '') = ?", it) }
        a["topic"].text()?.let { need("COALESCE(q.topic, '') = ?", it) }
        a["status"].text()?.let { need("q.checked = 1 AND q.status = ?", it) }
        a["kind"].text()?.let { need("q.kind = ?", it) }
        val exam = a["exam"].text()?.toLongOrNull()
        exam?.let { need("q.id IN (SELECT question_id FROM seen WHERE exam_id = ?)", it) }
        a["text"].text()?.trim()?.ifEmpty { null }?.let { t -> need("(q.text LIKE ? ESCAPE '\\' OR q.options LIKE ? ESCAPE '\\')", like(t)); args += like(t) }
        val from = a["from"].int() ?: 0
        val order = if (exam != null) "(SELECT number FROM seen s WHERE s.question_id = q.id AND s.exam_id = $exam LIMIT 1), q.id" else "q.id DESC"
        val sql = "WHERE " + where.joinToString(" AND ")
        return buildJsonObject {
            put("total", db.count("SELECT COUNT(*) FROM question q $sql", *args.toTypedArray()))
            putJsonArray("items") { store.questions("$sql ORDER BY $order LIMIT 40 OFFSET $from", *args.toTypedArray()).forEach { add(brief(it, exam)) } }
        }
    }

    private fun like(s: String) = "%" + s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    private fun brief(q: Question, exam: Long? = null) = buildJsonObject {
        put("id", q.id); put("kind", q.kind); put("text", q.text); putJsonArray("options") { q.options.forEach { add(it) } }; put("answer", q.answer); put("status", q.status.name); put("checked", q.checked)
        if (exam != null) put("number", db.one("SELECT number FROM seen WHERE question_id = ? AND exam_id = ? LIMIT 1", q.id, exam) { it.intOrNull(0) })
    }

    private fun question(id: Long): JsonElement? = store.question(id)?.let { q ->
        buildJsonObject {
            brief(q).forEach { (k, v) -> put(k, v) }
            put("printed", when (val p = q.printed) { is PrintedKey.Option -> JsonPrimitive(p.index); PrintedKey.NoCorrectOption -> JsonPrimitive("none"); PrintedKey.Missing -> JsonNull })
            put("note", q.note); put("explanation", q.explanation); put("source", q.source); put("old", q.old)
            put("subject", q.subject); put("subjectName", Subjects.find(q.subject)?.name); put("topic", q.topic); put("picture", q.picture)
            val other = q.doubt?.let { Reading.jsonIn(it) }
            if (other != null) putJsonObject("other") { put("text", other["q"].text()); putJsonArray("options") { unpack(other["o"].text()).forEach { add(it) } } }
            else putJsonArray("doubt") { unpack(q.doubt).forEach { add(it) } }
            putJsonArray("seen") {
                db.query("SELECT e.id, e.name, e.post, e.year, e.named, s.number, s.page_id, COALESCE(p.images, 0), p.book, p.book_page, f.name, p.no FROM seen s LEFT JOIN exam e ON e.id = s.exam_id LEFT JOIN page p ON p.id = s.page_id LEFT JOIN file f ON f.id = p.file_id WHERE s.question_id = ?", id) {
                    buildJsonObject {
                        put("exam", if (it.isNull(0)) null else it.long(0)); put("title", if (it.isNull(0) || it.int(4) == 0) null else title(ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3), null, null, null)))
                        put("number", it.intOrNull(5)); put("page", if (it.isNull(6)) null else it.long(6)); put("images", it.int(7)); put("book", it.text(8)); put("bookPage", it.intOrNull(9)); put("file", it.text(10)); put("no", it.intOrNull(11))
                    }
                }.forEach { add(it) }
            }
            putJsonArray("votes") { db.query("SELECT role, model, option, reason FROM vote WHERE question_id = ? ORDER BY CASE role WHEN 'FIRST' THEN 1 WHEN 'SECOND' THEN 2 ELSE 3 END", id) { buildJsonObject { put("model", it.text(1)); put("option", it.intOrNull(2)); put("reason", it.text(3)) } }.forEach { add(it) } }
            q.similarTo?.let(store::question)?.let { put("similar", brief(it)) }
        }
    }

    /** What the person writes always wins, and is never changed by an AI again. */
    private fun save(a: JsonObject): JsonElement {
        val id = a.id()
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        val text = a["text"].text()?.trim() ?: q.text
        val options = (a["options"] as? JsonArray)?.map { it.text().orEmpty().trim() } ?: q.options
        val none = a["none"].yes()
        val answer = if (none) null else if ("answer" in a) a["answer"].int() else q.answer
        if (text.isEmpty()) throw Refused("The question is empty.")
        if (q.kind == "mcq" && (options.size < 2 || options.any { it.isEmpty() })) throw Refused("Every option needs text.")
        if (q.kind == "mcq" && !none && (answer == null || answer !in options.indices)) throw Refused("Choose the right answer first.")
        val explanation = if ("explanation" in a) a["explanation"].text()?.trim()?.ifEmpty { null } else q.explanation
        val source = if (explanation != q.explanation) "user" else q.source
        val subject = a["subject"].text() ?: q.subject ?: "other"
        val topic = if ("topic" in a) a["topic"].text()?.ifEmpty { null } else if (subject != q.subject) null else q.topic
        db.run("UPDATE question SET text = ?, options = ?, answer = ?, status = ?, note = 'You set this answer.', explanation = ?, source = ?, subject = ?, topic = ?, doubt = NULL, checked = 1 WHERE id = ?",
            text, options.packed(), answer, if (none) Status.NO_CORRECT_OPTION.name else Status.VERIFIED.name, explanation, source, subject, topic, id)
        store.finder.put(Stored(id, text, options)); questionPrints.remove(id)
        return question(id)!!
    }

    /** Accepts one of two readings, or an answer as it stands. A question never checked goes to the AI. */
    private fun accept(id: Long, second: Boolean) {
        val q = store.question(id) ?: return
        val other = q.doubt?.let { Reading.jsonIn(it) }
        if (second && other != null) {
            val text = other["q"].text().orEmpty(); val options = unpack(other["o"].text())
            db.run("UPDATE question SET text = ?, options = ?, note = NULL, doubt = NULL, checked = 0 WHERE id = ?", text, options.packed(), id)
            store.finder.put(Stored(id, text, options)); questionPrints.remove(id)
            return
        }
        val voted = db.count("SELECT COUNT(*) FROM vote WHERE question_id = ?", id) > 0
        if (q.answer != null && voted) db.run("UPDATE question SET status = ?, note = 'You accepted this answer.', doubt = NULL WHERE id = ?", Status.VERIFIED.name, id)
        else db.run("UPDATE question SET note = NULL, doubt = NULL, checked = 0 WHERE id = ?", id)
    }

    // ---- review ----

    private fun reviewCount() = db.count("SELECT COUNT(*) FROM question WHERE checked = 1 AND kind = 'mcq' AND status IN ('NEEDS_REVIEW', 'INCOMPLETE')") + db.count("SELECT COUNT(*) FROM exam WHERE named = 0")

    private fun review() = buildJsonObject {
        putJsonArray("exams") {
            store.exams().filter { !it.named }.forEach { e ->
                addJsonObject {
                    put("id", e.id); put("count", db.count("SELECT COUNT(*) FROM seen WHERE exam_id = ?", e.id))
                    db.one("SELECT MIN(number), MAX(number) FROM seen WHERE exam_id = ?", e.id) { it.intOrNull(0) to it.intOrNull(1) }?.let { put("first", it.first); put("last", it.second) }
                    db.one("SELECT p.id, p.images, f.name, p.book FROM seen s JOIN page p ON p.id = s.page_id JOIN file f ON f.id = p.file_id WHERE s.exam_id = ? ORDER BY p.id LIMIT 1", e.id) { r -> put("page", r.long(0)); put("images", r.int(1)); put("file", r.text(2)); put("book", r.text(3)) }
                }
            }
        }
        putJsonArray("known") { store.exams().filter { it.named }.asReversed().take(100).forEach { addJsonObject { put("name", listOfNotNull(it.heading.name, it.heading.post).joinToString(", ")); put("year", it.heading.year); put("id", it.id) } } }
        putJsonArray("items") {
            store.questions("WHERE q.checked = 1 AND q.kind = 'mcq' AND q.status IN ('NEEDS_REVIEW', 'INCOMPLETE') ORDER BY q.id LIMIT 200").forEach { q -> add(JsonObject(brief(q) + mapOf("note" to JsonPrimitive(q.note), "twoReadings" to JsonPrimitive(q.doubt?.startsWith("{") == true)))) }
        }
    }

    private fun nameExam(a: JsonObject): JsonElement {
        val into = a["into"].text()?.toLongOrNull()?.let { id -> store.exams().firstOrNull { it.id == id } }
        val h = into?.heading ?: ExamHeading(a.str("name").trim().ifEmpty { throw Refused("Write the exam's name.") }, null, a["year"].int(), null, null, null)
        store.nameExam(a.id(), h)
        return JsonNull
    }

    // ---- settings ----

    private fun settings() = buildJsonObject {
        putJsonArray("keys") { Ai.PROVIDERS.forEach { p -> addJsonObject { put("provider", p); put("end", keys.get(p)?.takeIf { it.isNotBlank() }?.takeLast(4)) } } }
        putJsonObject("models") { Role.entries.forEach { r -> put(r.name, ai.model(r)?.toString()); put(r.name + ".own", store.setting("model.$r")) } }
        put("limit", ai.monthlyLimit()); put("spent", ai.spentThisMonth())
        putJsonArray("usage") {
            db.query("SELECT model, provider, COUNT(*), SUM(cost) FROM usage WHERE time >= ? GROUP BY model, provider ORDER BY 4 DESC, 3 DESC", store.now().minusSeconds(30L * 86400).toEpochMilli()) {
                buildJsonObject { put("model", it.text(0)); put("provider", it.text(1)); put("requests", it.int(2)); put("cost", it.real(3)) }
            }.forEach { add(it) }
        }
        put("freeToday", db.count("SELECT COUNT(*) FROM usage WHERE provider = 'gemini' AND time >= ?", Budget.nextFreeReset(store.now()).minusSeconds(86400).toEpochMilli()))
        putJsonArray("subjects") { Subjects.all.forEach { s -> addJsonObject { put("code", s.code); put("name", s.name); putJsonArray("topics") { s.topics.forEach { add(it) } } } } }
        put("lastBackup", store.setting("lastBackup")?.toLongOrNull())
    }

    private fun setOne(a: JsonObject) {
        val name = a.str("name"); val value = a["value"].text()?.trim()
        when {
            name == "limit" -> store.set(name, (value?.toDoubleOrNull()?.takeIf { it >= 0 } ?: throw Refused("Write the limit as a number.")).toString())
            name.startsWith("model.") && Role.entries.any { name == "model.$it" } -> store.set(name, value?.ifEmpty { null }?.also { Model.of(it) ?: throw Refused("Choose a provider and write the model's name.") })
            else -> throw Refused("Unknown setting.")
        }
    }

    /** One key per provider. When a list is given, only the first is used, because Google's terms forbid getting round its limits with many keys. */
    private fun importKeys(text: String): JsonElement {
        val o = Reading.jsonIn(text) ?: throw Refused("This is not a keys file. It should look like {\"gemini\": \"your-key\", \"openrouter\": \"\"}.")
        var extra = 0
        val saved = mutableListOf<String>()
        for (p in Ai.PROVIDERS) {
            val all = when (val v = o[p]) { is JsonArray -> v.mapNotNull { it.text() }; else -> listOfNotNull(v.text()) }.map { it.trim() }.filter { it.isNotEmpty() }
            if (all.isEmpty()) continue
            keys.set(p, all.first()); saved += p; extra += all.size - 1
        }
        if (saved.isEmpty()) throw Refused("No key was found in this file. The names can be: ${Ai.PROVIDERS.joinToString(", ")}.")
        return buildJsonObject { putJsonArray("saved") { saved.forEach { add(it) } }; put("extra", extra) }
    }

    private fun testKey(provider: String): JsonElement {
        val model = Role.entries.mapNotNull { ai.model(it) }.firstOrNull { it.provider == provider } ?: when (provider) {
            "gemini", "gemini_paid" -> Model(provider, Ai.LITE); "openrouter" -> Model(provider, "openai/gpt-6-luna"); "openai" -> Model(provider, "gpt-6-luna"); else -> Model(provider, "claude-haiku-5-5")
        }
        ai.stop = false
        ai.ask(model, "test", "Reply with the word OK.")
        return buildJsonObject { put("model", model.name) }
    }
}
