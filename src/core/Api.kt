package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*
import java.util.Base64

class Refused(message: String) : Exception(message)

/** Everything the screens can ask for. Screens send a name and JSON, and get JSON back. */
class Api(val store: Store, private val ai: Ai, private val keys: KeyBox, private val files: Files, pdfs: Files, val keeper: Keeper, words: Words, patience: Job.Patience = Job.Patience(), private val busy: (Boolean) -> Unit = {}) {
    private val db = store.db
    val job = Job(store, ai, files, patience)
    val desk = Desk(store, files, words)
    private val papers = Papers(store, pdfs)
    private val planner = Planner(store, ai)
    val prep = Prep(store, files, pdfs, papers, planner, { job.progress.running && !job.paused }, { job.ring() }).also { job.prep = it }
    private val update = AiUpdate(store, ai)
    val study = Study(store)
    val tests = Tests(store, study)

    init {
        // Once after coming from an older version: clear cases among the questions without a subject are filed by their words.
        if (store.setting("sorted") == null) { job.sortByWords(); store.set("sorted", "1") }
        if (store.setting("cleaned") == null) { store.clean(); store.set("cleaned", "1") }
    }

    fun call(name: String, a: JsonObject): JsonElement = when (name) {
        "home" -> home()
        "today" -> today()
        // review
        "waiting" -> JsonPrimitive(desk.waiting())
        "queue" -> desk.queue(a, job.progress.running)
        "cards" -> buildJsonArray { a.ids().take(40).forEach { id -> question(id)?.let { add(it) } } }
        "approve" -> desk.approve(a, a.id())
        "approveMany" -> desk.approveMany(a.ids())
        "reject" -> desk.reject(a.ids())
        "reopen" -> { desk.reopen(a.ids()); JsonNull }
        "undo" -> JsonPrimitive(desk.undo(a.str("token").toLong()))
        "keep" -> { desk.save(a, a.id()); planner.forgetQuestion(a.id()); question(a.id())!! }
        "crop" -> { desk.keepCrop(a.id(), Base64.getDecoder().decode(a.str("data"))); JsonNull }
        "recheck" -> { desk.recheck(a.ids(), a["answers"].yes(), a["reading"].yes()); status() }
        "lines" -> { desk.saveLines(a.str("page").toLong(), a["lines"]!!, a["text"].text()); planner.forgetPage(a.str("page").toLong()); JsonNull }
        // learning
        "again" -> again(a)
        "verify" -> job.verify(a.id()).let { v -> buildJsonObject { put("same", v.same); put("stored", v.stored); putJsonArray("votes") { v.votes.forEach { (m, o, why) -> addJsonObject { put("model", m); put("option", o); put("reason", why) } } }; put("left", desk.waiting()) } }
        "session" -> buildJsonArray { study.session(a.str("kind"), a["size"].int() ?: 10, a["subject"].text(), a["topic"].text()).forEach { add(shown(it)) } }
        "answer" -> study.answer(a.id(), a["chosen"].int(), a["feel"].text(), a["ms"].text()?.toDoubleOrNull()?.toLong() ?: 0, a["mode"].text() ?: "session").let { o -> val p = study.markDay(); buildJsonObject { put("days", o.days); put("mode", o.mode); put("answer", o.answerId); put("stubborn", o.stubborn); put("complete", p.complete); put("left", p.left); put("work", p.work); putJsonArray("reached") { gate.settle(p).forEach { add(it) } } } }
        "undoAnswer" -> JsonPrimitive(study.undoAnswer(a.str("answer").toLong()))
        "hold" -> { study.hold(a.id(), a["on"].yes()); JsonNull }
        "more" -> more(a.id())
        "pauseDays" -> { study.pause(a.num("days")); JsonNull }
        // rules
        "rules" -> gate.state()
        "rule" -> JsonPrimitive(gate.change(a))
        "ruleForget" -> { gate.forget(a.num("i")); JsonNull }
        "report" -> gate.report()
        // tests
        "testDaily" -> test(tests.daily())
        "testModel" -> test(tests.model(a))
        "testOpen" -> test(a["id"].text()?.toLongOrNull() ?: tests.openOne("model") ?: throw Refused("No test is open."))
        "testMark" -> { tests.mark(a.id(), a.num("position"), a["chosen"].int(), a["flag"].yes()); JsonNull }
        "testFinish" -> { tests.finish(a.id()); JsonObject(test(a.id()) + ("reached" to JsonArray(gate.settle().map(::JsonPrimitive)))) }
        "testDrop" -> { tests.drop(a.id()); JsonNull }
        "testChoices" -> testChoices(a["made"].yes())
        "progress" -> progress()
        "mistakes" -> mistakes()
        "week" -> week()
        // topics
        "subject" -> topics.subject(a.str("code"))
        "topic" -> topics.page(a.str("subject"), a["topic"].text().orEmpty())
        "topicNext" -> topics.next(skip = true)?.let(topics::json) ?: JsonNull
        "topicNote" -> adding.fromTopic(a.str("subject"), a.str("topic"))
        "topicSort" -> { if (ai.model(Role.FIRST) == null) throw AiTrouble(Trouble.NO_KEY, "Add an AI key in Settings first."); job.topicsOf(a.str("subject")); start(); status() }
        // written questions
        "written" -> written()
        "writtenNext" -> JsonPrimitive(study.written(a["form"].text(), 1, a["not"].text()?.toLongOrNull()).firstOrNull())
        "writtenAnswers" -> { improve(bare(a["id"].text()?.toLongOrNull())); status() }
        "improve" -> { improve(a.ids()); status() }
        "paper" -> test(tests.paper(a))
        // current affairs
        "news" -> news.state()
        "newsAsk" -> JsonPrimitive(news.ask(a["months"].int(), a["count"].int() ?: 25))
        "newsTake" -> news.take(a.str("text")).let { t -> buildJsonObject { put("added", t.added); put("had", t.had); put("bad", t.bad); put("waiting", desk.waiting()) } }
        // listening
        "hear" -> hear()
        "listen" -> buildJsonArray { study.toHear(a.str("kind"), a["subject"].text(), a["topic"].text()).mapNotNull(Listening::item).take(200).forEach { add(Listening.json(it)) } }
        // calculations
        "similar" -> buildJsonArray { similar.make(a.id()).forEach { f -> addJsonObject { put("text", f.text); putJsonArray("options") { f.options.forEach { add(it) } }; put("right", f.answer); put("explanation", f.steps) } } }
        "keepSimilar" -> similar.keep(a.id(), Similar.Fresh(a.str("text"), (a["options"] as? JsonArray).orEmpty().map { it.text().orEmpty() }, a.num("right"), a["explanation"].text().orEmpty(), null)).let { (id, had) -> buildJsonObject { put("id", id); put("had", had) } }
        "known" -> known(a)
        "cut" -> cut(a)
        "usable" -> JsonPrimitive(BanglaText.usablePdfText(a.str("text")))
        "file" -> JsonPrimitive(db.insert("INSERT INTO file(sha, name, kind, pages, created) VALUES(?,?,?,?,?)", a.str("sha"), a.str("name"), a.str("kind"), a.num("pages"), time))
        "pdf" -> papers.open(a)
        "pdfPart" -> papers.keep(a)
        "pdfInfo" -> papers.info(a.id())
        "pdfs" -> papers.list()
        "pdfForget" -> { papers.forget(a.id()); JsonNull }
        "leaf" -> { papers.leaf(a.str("file").toLong(), a.num("no"), Papers.EMPTY); JsonNull }
        "guess" -> buildJsonArray { (a["texts"] as? JsonArray).orEmpty().forEach { add(planner.questionsIn(it.text().orEmpty())) } }
        "estimate" -> planner.estimate(a.num("questions"), a["images"].int() ?: 0, a["letters"].int() ?: 0, a["make"].yes(), a["write"].yes())
        "batch" -> JsonPrimitive(db.insert("INSERT INTO batch(created) VALUES(?)", time))
        "page" -> page(a)
        "plan" -> planner.plan(::title)
        "decide" -> decide(a)
        // adding
        "exams" -> exams()
        "add" -> adding.pages(a)
        "addText" -> adding.text(a)
        "noteFrom" -> adding.fromQuestion(a.id())
        "omitted" -> adding.omitted()
        "bringBack" -> adding.bringBack(a.ids())
        "omittedOk" -> adding.dismiss(a.ids())
        // the phone's own part, asked for by the helper in the background
        "todoNext" -> prep.next(a.str("who"))
        "helper" -> buildJsonObject { put("left", if (job.progress.running && !job.paused) prep.left else 0); put("alive", prep.alive) }
        "todoBeat" -> { prep.alive(a.str("who")); JsonNull }
        "todoDone" -> { prep.done(a.id()); JsonNull }
        "todoFail" -> { prep.fail(a.id(), a["why"].text() ?: "This page could not be prepared."); JsonNull }
        "failed" -> failed()
        "failedDrop" -> { prep.drop(false); db.together { store.pages("state = 'fail'").forEach { throwAway(it.id, "fail") } }; JsonNull }
        "todoDrop" -> { prep.drop(a["all"].yes()); status() }
        "start" -> { start(); status() }
        "pause" -> { store.set("work.on", null); job.pause(); status() }
        "retry" -> { prep.retry(); db.run("UPDATE page SET state = 'queue', problem = NULL WHERE state = 'fail'"); db.run("UPDATE batch SET grouped = 0 WHERE id IN (SELECT batch_id FROM page WHERE state = 'queue')"); JsonNull }
        "status" -> status()
        "folders" -> folders()
        "list" -> list(a)
        "question" -> question(a.id()) ?: throw Refused("This question no longer exists.")
        "delete" -> { store.delete(a.id()); JsonNull }
        "unnamed" -> unnamed()
        "nameExam" -> nameExam(a)
        "settings" -> settings()
        "set" -> setOne(a).let { at -> JsonObject(settings() + ("later" to JsonPrimitive(at))) }
        "importKeys" -> importKeys(a.str("text"))
        "setKey" -> { if (ai.data.company(a.str("provider")) == null) throw Refused("Unknown company."); keys.set(a.str("provider"), a["key"].text()?.trim()?.ifEmpty { null }); settings() }
        "backups" -> buildJsonArray { keeper.list().forEach { addJsonObject { put("name", it.name); put("time", it.time.toEpochMilli()); put("questions", it.questions) } } }
        "backupNow" -> JsonPrimitive(keeper.save())
        "backupDue" -> JsonPrimitive(if (job.progress.running) null else keeper.saveIfDue())
        "offer" -> info(keeper.offer(Base64.getDecoder().decode(a.str("data"))))
        "offerOwn" -> info(keeper.offerOwn(a.str("name")))
        "restore" -> restore(a)
        "driveSaved" -> { store.set("lastDrive", time.toString()); JsonNull }
        "noticeRead" -> { store.set("notice", null); JsonNull }
        "foundNo" -> { store.set("cloud.own", "1"); JsonNull }
        "testKey" -> testKey(a.str("provider"))
        // the list of AI models
        "aiPrompt" -> JsonPrimitive(update.prompt())
        "aiCheck" -> update.check()
        "aiOffer" -> update.offer(a.str("text"), a["sample"].text()?.let { AiUpdate.Sample(it, Base64.getDecoder().decode(a.str("picture"))) })
        "aiUse" -> { update.use(); settings() }
        "aiBack" -> { update.back(); settings() }
        else -> throw Refused("Unknown request: $name")
    }

    fun info(i: BackupInfo) = buildJsonObject { put("time", i.time); put("questions", i.questions); put("exams", i.exams); put("learned", i.learned); put("days", i.days) }

    private fun restore(a: JsonObject): JsonElement {
        if (job.progress.running) throw Refused("Pause the import first.")
        val part = when (a["part"].text()) { "questions" -> Part.QUESTIONS; "progress" -> Part.PROGRESS; else -> Part.BOTH }
        val n = keeper.restore(part, a["merge"].yes())
        // Pages that were not read yet need their pictures, and a backup has none. On another phone they are chosen again.
        db.run("DELETE FROM todo"); db.run("DELETE FROM page WHERE state = 'new'")
        store.pages("state IN ('wait', 'queue') AND mode <> 'typed'").filter { files.size(picture(it.id, 0)) == 0L }.forEach { db.run("DELETE FROM page WHERE id = ?", it.id) }
        prep.count(); planner.forget(); ai.reload(); job.sortByWords(); store.clean()
        return JsonPrimitive(n)
    }

    /** The same as [call], with text in and out, and problems turned into a message. */
    fun answer(name: String, args: String): String = try {
        buildJsonObject { put("ok", call(name, if (args.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(args).jsonObject)) }.toString()
    } catch (e: Exception) {
        buildJsonObject { put("error", explain(e)) }.toString()
    }

    private fun explain(e: Exception): String {
        val m = e.message.orEmpty()
        return when {
            e is Refused || e is AiTrouble || e is BadBackup || e is BadAiData -> m
            "malformed" in m || "not a database" in m -> "A file of the app is damaged. Restart the phone and open the app again. It then brings back your newest backup by itself."
            "disk is full" in m || "No space left" in m -> "The phone is full. Make some room, then try again."
            else -> "Something went wrong: ${e.javaClass.simpleName} $m"
        }
    }

    private val time get() = store.now().toEpochMilli()
    private fun JsonObject.str(k: String) = this[k].text() ?: throw Refused("Missing $k.")
    private fun JsonObject.num(k: String) = this[k].int() ?: throw Refused("Missing $k.")
    private fun JsonObject.ids() = (this["ids"] as? JsonArray)?.mapNotNull { it.text()?.toLongOrNull() } ?: listOf(id())
    private fun JsonObject.id() = this["id"].text()?.toLongOrNull() ?: throw Refused("Missing id.")

    private fun home() = buildJsonObject {
        put("questions", db.count("SELECT COUNT(*) FROM question"))
        put("exams", db.count("SELECT COUNT(*) FROM exam"))
        put("review", desk.waiting()); put("unnamed", db.count("SELECT COUNT(*) FROM exam WHERE named = 0"))
        putJsonObject("statuses") { db.query("SELECT status, COUNT(*) FROM question WHERE checked = 1 GROUP BY status") { it.text(0)!! to it.int(1) }.forEach { put(it.first, it.second) } }
        put("approved", db.count("SELECT COUNT(*) FROM question WHERE review = 1"))
        put("unchecked", job.waitingChecks())
        put("queued", job.waitingPages())
        put("undecided", db.count("SELECT COUNT(*) FROM page WHERE state = 'wait'"))
        put("failed", db.count("SELECT COUNT(*) FROM page WHERE state = 'fail'") + prep.failed())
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
        // A tilted photo is turned straight first and then comes again.
        if (!a["straight"].yes()) Layout.lean(image).let { if (it != 0.0) return buildJsonObject { put("lean", it) } }
        return buildJsonObject { putJsonArray("pages") { Layout.cut(image, !a["together"].yes()).forEach { c -> addJsonArray { c.columns.forEach { add(box(it)) } } } } }
    }

    private fun page(a: JsonObject): JsonElement {
        val images = (a["images"] as? JsonArray).orEmpty().map { Base64.getDecoder().decode(it.text()!!) }
        val text = a.str("text")
        val file = a.str("file").toLong()
        val id = db.insert(
            "INSERT INTO page(batch_id, file_id, no, part, mode, text, whole, images, state, created, next) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            // The helper's pages stay hidden until it has cut the whole page. Then the app decides what happens with them.
            a.str("batch").toLong(), file, a.num("no"), a.num("part"), a.str("mode"), text, if (a["whole"].yes()) 1 else 0, images.size, if ("todo" in a) "new" else "wait", time, a["next"].text()?.take(500)?.ifBlank { null }
        )
        db.run("DELETE FROM leaf WHERE file_id = ? AND no = ?", file, a.num("no"))
        (a["lines"] as? JsonArray)?.let { db.run("UPDATE page SET lines = ? WHERE id = ?", it.toString(), id) }
        images.forEachIndexed { i, b -> files.write(picture(id, i), b) }
        return JsonPrimitive(id)
    }

    private fun title(h: ExamHeading) = desk.title(h)

    private fun decide(a: JsonObject): JsonElement = db.together {
        (a["read"] as? JsonArray).orEmpty().forEach { id -> db.run("UPDATE page SET state = 'queue' WHERE id = ? AND state = 'wait'", id.text()?.toLong()); db.run("UPDATE batch SET grouped = 0 WHERE id = (SELECT batch_id FROM page WHERE id = ?)", id.text()?.toLong()) }
        (a["skip"] as? JsonArray).orEmpty().forEach { throwAway(it.text()!!.toLong()) }
        buildJsonObject { put("queued", job.waitingPages()) }
    }

    /** Pages that could not be read, by the phone or by the AI, and why. */
    private fun failed() = buildJsonArray {
        prep.problems().forEach { add(it) }
        db.query("SELECT p.id, f.name, f.kind, p.no, p.problem, p.images FROM page p LEFT JOIN file f ON f.id = p.file_id WHERE p.state = 'fail' ORDER BY p.id") { r -> buildJsonObject { put("name", r.text(1)); if (r.text(2) == "pdf") put("no", r.int(3)); put("problem", r.text(4)); if (r.int(5) > 0) put("page", r.long(0)) } }.forEach { add(it) }
    }

    private fun throwAway(id: Long, state: String = "wait") {
        store.pages("id = ? AND state = '$state'", id).firstOrNull()?.let { p ->
            repeat(p.images) { files.delete(picture(id, it)) }
            db.run("DELETE FROM page WHERE id = ?", id)
            // The app remembers which pages of a PDF were left out, so it does not ask about them again.
            val pdf = db.one("SELECT kind FROM file WHERE id = ?", p.file) { it.text(0) } == "pdf"
            if (pdf && db.count("SELECT COUNT(*) FROM page WHERE file_id = ? AND no = ?", p.file, p.no) == 0) papers.leaf(p.file, p.no, Papers.LEFT_OUT)
        }
        db.run("DELETE FROM file WHERE kind <> 'pdf' AND id NOT IN (SELECT file_id FROM page) AND id NOT IN (SELECT file_id FROM todo)")
        db.run("DELETE FROM batch WHERE id NOT IN (SELECT batch_id FROM page) AND id NOT IN (SELECT batch_id FROM todo)")
    }

    // ---- the work in the background ----

    /** "work.on" remembers that the work should go on, also when the phone restarts or stops the app. "work.at": when a daily limit is over. */
    private fun start() {
        job.start({ store.set("work.on", "1"); store.set("work.at", null); busy(true) }) {
            val p = job.progress
            // Free requests come back every day, so the work goes on by itself then.
            if (p.trouble == Trouble.DAILY_LIMIT) store.set("work.at", Budget.nextFreeReset(store.now()).plusSeconds(300).toEpochMilli().toString()) else store.set("work.on", null)
            runCatching { prep.tidy(); papers.tidy(); keeper.save() }
            busy(false)
        }
    }

    private fun open() = prep.left > 0 || job.waitingPages() > 0 || job.waitingLooks() > 0 || job.waitingChecks() > 0

    /** Goes on with work that was cut off or that waited for a new day. Returns true when it runs. */
    fun resume(): Boolean {
        if (job.progress.running) { job.ring(); return true }
        val at = store.setting("work.at")?.toLongOrNull() ?: 0L
        if (store.setting("work.on") != "1" || time < at) return false
        if (!open()) { store.set("work.on", null); store.set("work.at", null); return false }
        start(); return true
    }

    /** When the phone should look again whether the work can go on, or null. */
    fun workAgain(): Long? = if (store.setting("work.on") != "1") null else maxOf(store.setting("work.at")?.toLongOrNull() ?: 0L, time + 10 * 60_000L)

    private fun status() = job.progress.let { p ->
        buildJsonObject {
            put("running", p.running); put("stage", p.stage); put("done", p.done); put("total", p.total); put("message", p.message); put("added", p.added); put("known", p.known); put("trouble", p.trouble?.name)
            put("resting", p.resting); put("phone", prep.left); put("helped", prep.alive)
            put("queued", job.waitingPages()); put("unchecked", job.waitingChecks()); put("looks", job.waitingLooks()); put("unsorted", job.withoutSubject())
            put("again", store.setting("work.at")?.toLongOrNull())
            put("undecided", db.count("SELECT COUNT(*) FROM page WHERE state = 'wait'")); put("omitted", adding.omittedPages()); put("failed", db.count("SELECT COUNT(*) FROM page WHERE state = 'fail'") + prep.failed())
            if (!p.running && p.stage == "Finished") papers.next()?.let { put("next", it) }
        }
    }

    private val adding = Adding(store, ai, prep)
    val topics = Topics(store, study, adding)
    val gate = Gate(store, study, topics)
    private val similar = Similar(store, ai)
    private val news = News(store)

    /** For the exam field: the person's own exams, the one used last first, with how many questions each has. */
    private fun exams() = buildJsonArray {
        db.query("SELECT e.id, e.name, e.post, e.year, COUNT(s.question_id), MAX(s.rowid) FROM exam e JOIN seen s ON s.exam_id = e.id WHERE e.named = 1 GROUP BY e.id ORDER BY 6 DESC") {
            buildJsonObject { put("id", it.long(0)); put("name", listOfNotNull(it.text(1), it.text(2)).joinToString(", ")); put("year", it.intOrNull(3)); put("count", it.int(4)) }
        }.forEach { add(it) }
    }

    // ---- bank ----

    private fun folders() = buildJsonObject {
        val counts = db.query("SELECT COALESCE(subject, ''), COALESCE(topic, ''), COUNT(*) FROM question WHERE kind = 'mcq' AND review = 1 GROUP BY 1, 2") { Triple(it.text(0)!!, it.text(1)!!, it.int(2)) }
        putJsonArray("subjects") {
            for (s in Subjects.all) {
                val mine = counts.filter { it.first == s.code }
                if (mine.isEmpty()) continue
                addJsonObject { put("code", s.code); put("name", s.name); put("count", mine.sumOf { it.third }); putJsonArray("topics") { mine.sortedByDescending { it.third }.forEach { addJsonObject { put("name", it.second); put("count", it.third) } } } }
            }
        }
        put("unfiled", counts.filter { it.first == "" }.sumOf { it.third })
        for (k in Kind.ALL.drop(1)) put(k, db.count("SELECT COUNT(*) FROM question WHERE kind = '$k' AND review = 1"))
        putJsonArray("exams") {
            db.query("SELECT e.id, e.name, e.post, e.year, e.named, COUNT(s.question_id), MIN(s.number), MAX(s.number), (SELECT COUNT(DISTINCT s2.question_id) FROM seen s2 JOIN question q2 ON q2.id = s2.question_id WHERE s2.exam_id = e.id AND q2.review = 1) FROM exam e JOIN seen s ON s.exam_id = e.id GROUP BY e.id ORDER BY e.year DESC, e.id DESC") {
                buildJsonObject { put("id", it.long(0)); put("title", title(ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3)))); put("named", it.int(4) == 1); put("count", it.int(5)); put("first", it.intOrNull(6)); put("last", it.intOrNull(7)); put("approved", it.int(8)) }
            }.forEach { add(it) }
        }
    }

    private fun list(a: JsonObject): JsonElement {
        val where = mutableListOf("q.review = 1"); val args = mutableListOf<Any?>()
        fun need(sql: String, value: Any?) { where += sql; args += value }
        a["subject"].text()?.let { need("COALESCE(q.subject, '') = ?", it); if ("kind" !in a) where += "q.kind = 'mcq'" }
        a["topic"].text()?.let { need("COALESCE(q.topic, '') = ?", it) }
        a["status"].text()?.let { need("q.checked = 1 AND q.status = ?", it) }
        a["kind"].text()?.let { need("q.kind = ?", it) }
        a["form"].text()?.let { need("COALESCE(q.form, 'short') = ?", it) }
        val exam = a["exam"].text()?.toLongOrNull()
        exam?.let { need("q.id IN (SELECT question_id FROM seen WHERE exam_id = ?)", it) }
        a["text"].text()?.trim()?.ifEmpty { null }?.let { t -> need("(q.text LIKE ? ESCAPE '\\' OR q.options LIKE ? ESCAPE '\\')", like(t)); args += like(t) }
        val from = a["from"].int() ?: 0
        // On the page of a topic the questions that were asked most often stand first.
        val asked = a["order"].text() == "asked"
        val order = if (asked) "(SELECT COUNT(DISTINCT s.exam_id) FROM seen s WHERE s.question_id = q.id) DESC, q.id" else if (exam != null) "(SELECT number FROM seen s WHERE s.question_id = q.id AND s.exam_id = $exam LIMIT 1), q.id" else "q.id DESC"
        val sql = "WHERE " + where.joinToString(" AND ")
        return buildJsonObject {
            put("total", db.count("SELECT COUNT(*) FROM question q $sql", *args.toTypedArray()))
            putJsonArray("items") { store.questions("$sql ORDER BY $order LIMIT 40 OFFSET $from", *args.toTypedArray()).forEach { q -> add(if (!asked) brief(q, exam) else JsonObject(brief(q) + mapOf("exams" to JsonPrimitive(db.count("SELECT COUNT(DISTINCT exam_id) FROM seen WHERE question_id = ${q.id}")), "missed" to JsonPrimitive(db.count("SELECT lapses FROM card WHERE question_id = ${q.id}"))))) } }
        }
    }

    private fun like(s: String) = "%" + s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

    /** The mark on what an AI added to a note is not for the eyes. */
    private fun shownLines(q: Question) = if (q.kind == Kind.NOTE) q.options.map(Notes::own) else q.options

    private fun brief(q: Question, exam: Long? = null) = buildJsonObject {
        put("id", q.id); put("kind", q.kind); put("text", q.text); putJsonArray("options") { shownLines(q).forEach { add(it) } }; put("answer", q.answer); put("status", q.status.name); put("checked", q.checked); put("review", q.review); put("made", q.made)
        if (q.kind == Kind.WRITTEN) { put("form", Written.form(q)); put("marks", Written.marks(q)); put("printedMarks", q.marks); put("minutes", Written.minutes(q)); put("percent", study.lastTime(q.id)); put("answered", q.explanation != null) }
        if (exam != null) put("number", db.one("SELECT number FROM seen WHERE question_id = ? AND exam_id = ? LIMIT 1", q.id, exam) { it.intOrNull(0) })
    }

    private fun question(id: Long): JsonElement? = store.question(id)?.let { q ->
        buildJsonObject {
            brief(q).forEach { (k, v) -> put(k, v) }
            put("printed", when (val p = q.printed) { is PrintedKey.Option -> JsonPrimitive(p.index); PrintedKey.NoCorrectOption -> JsonPrimitive("none"); PrintedKey.Missing -> JsonNull })
            put("note", q.note); put("explanation", q.explanation); put("source", q.source); put("old", q.old); put("tip", q.tip)
            if (q.kind == Kind.NOTE) putJsonArray("added") { q.options.forEachIndexed { i, l -> if (Notes.added(l)) add(i) } }
            put("subject", q.subject); put("subjectName", Subjects.find(q.subject)?.name); put("topic", q.topic); put("picture", q.picture); put("more", q.more); put("changes", q.changes); put("confirmed", q.fresh)
            putJsonArray("unclear") { desk.unclear(q).forEach { add(it) } }
            if (q.review == Store.WAITING) put("why", desk.hold(q))
            put("own", ownText(q)); put("link", News.link(q.note)); put("sum", Similar.fits(q)); put("facts", ofQuestions(q))
            put("page", q.pageId); q.pageId?.let { p -> put("images", db.count("SELECT images FROM page WHERE id = ?", p)); put("lined", db.count("SELECT lines IS NOT NULL FROM page WHERE id = ?", p) == 1) }
            put("place", q.place?.let { Json.parseToJsonElement(it) } ?: JsonNull)
            // Web pages saved as PDF often cut a question between two pages.
            q.pageId?.let { p -> store.pages("id = ? AND mode = 'text'", p).firstOrNull() }?.let { p ->
                fun near(no: Int) = db.one("SELECT id FROM page WHERE file_id = ? AND no = ? AND images > 0 ORDER BY id DESC LIMIT 1", p.file, no) { it.long(0) }
                put("before", near(p.no - 1)); put("after", near(p.no + 1))
            }
            db.one("SELECT stability, due, last, reps, lapses, hold FROM card WHERE question_id = ?", q.id) { r -> buildJsonObject { put("recall", Fsrs.recall(study.today() - r.long(2), r.real(0))); put("due", r.long(1) - study.today()); put("reps", r.int(3)); put("lapses", r.int(4)); put("hold", r.int(5) == 1) } }?.let { put("card", it) }
            val other = q.doubt?.let { Reading.jsonIn(it) }
            if (other != null) putJsonObject("other") { put("text", other["q"].text()); putJsonArray("options") { unpack(other["o"].text()).forEach { add(it) } } }
            else putJsonArray("doubt") { unpack(q.doubt).forEach { add(it) } }
            putJsonArray("seen") {
                db.query("SELECT e.id, e.name, e.post, e.year, e.named, s.number, s.page_id, COALESCE(p.images, 0), f.name, p.no FROM seen s LEFT JOIN exam e ON e.id = s.exam_id LEFT JOIN page p ON p.id = s.page_id LEFT JOIN file f ON f.id = p.file_id WHERE s.question_id = ?", id) {
                    buildJsonObject {
                        put("exam", if (it.isNull(0)) null else it.long(0)); put("title", if (it.isNull(0) || it.int(4) == 0) null else title(ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3))))
                        put("number", it.intOrNull(5)); put("page", if (it.isNull(6)) null else it.long(6)); put("images", it.int(7)); put("file", it.text(8)); put("no", it.intOrNull(9))
                    }
                }.forEach { add(it) }
            }
            putJsonArray("votes") { db.query("SELECT role, model, option, reason FROM vote WHERE question_id = ? ORDER BY CASE role WHEN 'FIRST' THEN 1 WHEN 'SECOND' THEN 2 ELSE 3 END", id) { buildJsonObject { put("model", it.text(1)); put("option", it.intOrNull(2)); put("reason", it.text(3)) } }.forEach { add(it) } }
            q.similarTo?.let(store::question)?.let { put("similar", brief(it)) }
        }
    }

    /** True for a note that was made from questions of the bank. */
    private fun ofQuestions(q: Question) = q.kind == Kind.NOTE && q.pageId != null && db.count("SELECT COUNT(*) FROM page WHERE id = ${q.pageId} AND mode = 'typed' AND heading LIKE '{\"from\"%'") > 0

    /** The words the person wrote or pasted, from which this was made. */
    private fun ownText(q: Question): String? = q.pageId?.let { p -> db.one("SELECT text FROM page WHERE id = ? AND mode = 'typed' AND text <> ''", p) { it.text(0) } }?.let { if (it.length > 2500) it.take(2500) + "…" else it }

    // ---- review ----

    /** Exams whose name could not be found on any page. */
    private fun unnamed() = buildJsonObject {
        putJsonArray("exams") {
            store.exams().filter { !it.named }.forEach { e ->
                addJsonObject {
                    put("id", e.id); put("count", db.count("SELECT COUNT(*) FROM seen WHERE exam_id = ?", e.id))
                    db.one("SELECT MIN(number), MAX(number) FROM seen WHERE exam_id = ?", e.id) { it.intOrNull(0) to it.intOrNull(1) }?.let { put("first", it.first); put("last", it.second) }
                    db.one("SELECT p.id, p.images, f.name FROM seen s JOIN page p ON p.id = s.page_id JOIN file f ON f.id = p.file_id WHERE s.exam_id = ? ORDER BY p.id LIMIT 1", e.id) { r -> put("page", r.long(0)); put("images", r.int(1)); put("file", r.text(2)) }
                }
            }
        }
        putJsonArray("known") { store.exams().filter { it.named }.asReversed().take(100).forEach { addJsonObject { put("name", listOfNotNull(it.heading.name, it.heading.post).joinToString(", ")); put("year", it.heading.year); put("id", it.id) } } }
    }

    private fun nameExam(a: JsonObject): JsonElement {
        val into = a["into"].text()?.toLongOrNull()?.let { id -> store.exams().firstOrNull { it.id == id } }
        val h = into?.heading ?: ExamHeading(a.str("name").trim().ifEmpty { throw Refused("Write the exam's name.") }, null, a["year"].int())
        store.nameExam(a.id(), h)
        return JsonNull
    }

    // ---- written questions ----

    /** Approved written questions without an answer, or only the one with this number. */
    /** The AI writes a better version of notes, words and written answers. They wait in Review again. */
    private fun improve(ids: List<Long>) {
        if (ai.makers().isEmpty()) throw AiTrouble(Trouble.NO_KEY, "Add an AI key in Settings first.")
        db.together { ids.forEach { db.run("UPDATE question SET review = 0, checked = 0, reread = ${Job.BETTER}, note = NULL WHERE id = ? AND kind <> 'mcq'", it) } }
        start()
    }

    private fun bare(id: Long? = null) = db.query("SELECT q.id FROM question q WHERE ${Written.WHERE} AND q.explanation IS NULL AND q.options = '[]'" + if (id != null) " AND q.id = $id" else "") { it.long(0) }

    private fun written() = buildJsonObject {
        val t = study.today()
        putJsonObject("forms") { val n = db.query("SELECT COALESCE(q.form, 'short'), COUNT(*) FROM question q WHERE ${Written.WHERE} GROUP BY 1") { it.text(0)!! to it.int(1) }.toMap(); Written.FORMS.forEach { put(it, n[it] ?: 0) } }
        put("due", db.count("SELECT COUNT(*) FROM card c JOIN question q ON q.id = c.question_id WHERE c.hold = 0 AND c.due <= $t AND c.last < $t AND ${Written.WHERE}"))
        put("bare", bare().size); put("waiting", db.count("SELECT COUNT(*) FROM question WHERE kind = 'written' AND review = 0"))
        putJsonArray("papers") { db.query("SELECT e.id, e.name, e.post, e.year, COUNT(DISTINCT q.id) FROM exam e JOIN seen s ON s.exam_id = e.id JOIN question q ON q.id = s.question_id WHERE e.named = 1 AND ${Written.WHERE} GROUP BY e.id HAVING COUNT(DISTINCT q.id) >= 2 ORDER BY e.year DESC, e.id DESC LIMIT 60") { r -> Triple(r.long(0), title(ExamHeading(r.text(1)!!, r.text(2), r.intOrNull(3))), r.int(4)) }.forEach { (id, name, n) ->
            val all = store.questions("WHERE ${Written.WHERE} AND q.id IN (SELECT question_id FROM seen WHERE exam_id = $id)"); addJsonObject { put("id", id); put("title", name); put("count", n); put("minutes", all.sumOf(Written::minutes)); put("marks", all.sumOf(Written::marks)) } } }
        put("open", tests.openOne(Tests.PAPER))
        putJsonArray("past") { db.query("SELECT id, title, created FROM test WHERE kind = '${Tests.PAPER}' AND finished IS NOT NULL ORDER BY id DESC LIMIT 20") { Triple(it.long(0), it.text(1), it.long(2)) }.forEach { (id, name, c) -> val s = tests.paperScore(id); addJsonObject { put("id", id); put("title", name); put("time", c); put("marks", s.first); put("full", s.second) } } }
    }

    // ---- listening ----

    /** What there is to listen to, and how much of it. */
    private fun hear() = buildJsonObject {
        fun n(kind: String, subject: String? = null, topic: String? = null) = study.toHear(kind, subject, topic).count { Listening.item(it) != null }.coerceAtMost(200)
        for (kind in listOf("today", "week", "mistakes", Kind.NOTE, Kind.WORD, Kind.WRITTEN)) put(kind, n(kind))
        topics.next()?.let { t -> n("topic", t.subject, t.topic).takeIf { it > 0 }?.let { putJsonObject("topic") { put("subject", t.subject); put("topic", t.topic); put("count", it) } } }
    }

    // ---- learning ----

    /** A thing in one line and its answer in another, for lists that are read through. */
    private fun line(q: Question) = buildJsonObject {
        put("id", q.id); put("kind", q.kind); put("text", q.text)
        put("answer", when (q.kind) { Kind.MCQ -> q.answer?.let(q.options::getOrNull); Kind.WORD -> q.options.firstOrNull(); Kind.NOTE -> q.options.joinToString("\n") { Notes.plain(it) }; else -> q.explanation })
    }

    private fun week() = buildJsonObject {
        val all = study.week(); put("day", study.today())
        putJsonArray("days") { all.groupBy { it.day }.forEach { (d, l) -> addJsonObject { put("day", d); putJsonArray("items") { l.forEach { add(JsonObject(line(it.question) + ("missed" to JsonPrimitive(it.missed)))) } } } } }
    }

    /** Everything that was missed and is not known well yet, the most stubborn first, and what the person has put to rest. */
    private fun mistakes() = buildJsonArray {
        val t = study.today()
        val rows = db.query("SELECT c.question_id, c.lapses, c.due, c.hold FROM card c JOIN question q ON q.id = c.question_id WHERE ${Study.MISSED} AND ${Study.LEARN} ORDER BY c.hold, c.lapses DESC, c.last DESC LIMIT 300") { listOf(it.long(0), it.long(1), it.long(2), it.long(3)) }
        rows.forEach { (id, lapses, due, hold) -> store.question(id)?.let { q -> add(JsonObject(line(q) + mapOf("lapses" to JsonPrimitive(lapses), "due" to JsonPrimitive(due - t), "hold" to JsonPrimitive(hold == 1L)))) } }
    }

    /** A question that was corrected while it was on the screen, in the same order as before where that still fits. */
    private fun again(a: JsonObject): JsonElement {
        val q = store.question(a.id()) ?: throw Refused("This question no longer exists.")
        val order = (a["order"] as? JsonArray)?.mapNotNull { it.int() }.orEmpty()
        return JsonObject(shown(Shown(q, order.takeIf { it.sorted() == q.options.indices.toList() } ?: q.options.indices.toList())) + ("approved" to JsonPrimitive(q.review == Store.APPROVED)))
    }

    private fun shown(s: Shown) = s.question.let { q ->
        buildJsonObject {
            put("id", q.id); put("kind", q.kind); put("made", q.made); put("text", q.text); putJsonArray("options") { shownLines(q).let { l -> s.order.forEach { add(l[it]) } } }; put("tip", q.tip); putJsonArray("order") { s.order.forEach { add(it) } }
            put("right", if (q.kind == Kind.MCQ) s.order.indexOf(q.answer) else -1); if (q.kind != Kind.MCQ && !ofQuestions(q)) put("own", ownText(q)); put("explanation", q.explanation); put("source", q.source); put("more", q.more); put("subject", Subjects.find(q.subject)?.name); put("topic", q.topic); put("changes", q.changes == true); put("confirmed", q.fresh); put("sum", Similar.fits(q)); put("link", News.link(q.note))
            if (q.kind == Kind.WRITTEN) { put("form", Written.form(q)); put("marks", Written.marks(q)); put("minutes", Written.minutes(q)) }
            put("picture", q.picture); put("exams", examsOf(q.id)); put("fresh", db.count("SELECT COUNT(*) FROM card WHERE question_id = ?", q.id) == 0)
            // Under a note stands the page it was made from.
            if (q.picture || q.kind != Kind.MCQ) { put("page", q.pageId); put("images", q.pageId?.let { db.count("SELECT images FROM page WHERE id = ?", it) } ?: 0); put("place", q.place?.let { Json.parseToJsonElement(it) } ?: JsonNull) }
        }
    }

    private fun examsOf(id: Long) = db.query("SELECT DISTINCT e.name, e.post, e.year FROM seen s JOIN exam e ON e.id = s.exam_id WHERE s.question_id = ? AND e.named = 1 LIMIT 3", id) { title(ExamHeading(it.text(0)!!, it.text(1), it.intOrNull(2))) }.joinToString(" · ")

    private fun today() = buildJsonObject {
        val p = study.markDay(); val s = study.streak(); val g = study.goals(); val seconds = study.secondsPerQuestion()
        put("day", p.day); put("streak", s.length); put("spare", s.spare); put("toNextSpare", s.toNextSpare); put("best", s.best); put("least", Streak.LEAST)
        putJsonArray("week") { for (d in p.day - 6..p.day) addJsonObject { put("day", d); put("mark", (s.marks[d] ?: DayMark.NONE).name) } }
        putJsonObject("fresh") { put("done", p.freshDone); put("target", p.freshTarget); put("unseen", p.unseen) }
        putJsonObject("old") { put("done", p.oldDone); put("target", p.oldTarget); put("due", p.due) }
        putJsonObject("test") { put("needed", p.testNeeded); put("done", p.testDone); put("size", g.test); db.one("SELECT id FROM test WHERE kind = 'daily' AND day = ${p.day} AND finished IS NOT NULL ORDER BY id DESC LIMIT 1") { it.long(0) }?.let { id -> put("id", id); tests.score(id).let { put("right", it.right); put("total", it.right + it.wrong + it.skipped) } } }
        putJsonObject("desk") { put("done", p.deskDone); put("target", p.deskTarget); put("waiting", desk.waiting()) }
        put("work", p.work); put("answers", p.answers); put("left", p.left); put("complete", p.complete); put("minutes", Math.ceil((p.left + (if (p.testNeeded && !p.testDone) g.test else 0)) * seconds / 60).toInt())
        put("away", p.away); put("eased", p.eased); put("full", p.full); put("pausedUntil", study.pausedUntil()); put("popups", study.popupsLeft())
        g.exam?.let { e -> putJsonObject("exam") { put("name", g.examName); put("days", e.toEpochDay() - java.time.LocalDate.now().toEpochDay()); put("date", e.toString()) } }
        put("model", tests.openOne("model")); put("approved", db.count("SELECT COUNT(*) FROM question WHERE review = 1")); put("mistakes", study.mistakes()); put("lately", study.weekCount()); put("written", db.count("SELECT COUNT(*) FROM question q WHERE ${Written.WHERE}")); put("writtenDue", db.count("SELECT COUNT(*) FROM card c JOIN question q ON q.id = c.question_id WHERE c.hold = 0 AND c.due <= ${p.day} AND c.last < ${p.day} AND ${Written.WHERE}")); put("topic", topics.next()?.let(topics::json) ?: JsonNull)
        put("undecided", db.count("SELECT COUNT(*) FROM page WHERE state = 'wait'")); put("failed", db.count("SELECT COUNT(*) FROM page WHERE state = 'fail'") + prep.failed()); put("unnamed", db.count("SELECT COUNT(*) FROM exam WHERE named = 0"))
        put("outdated", desk.outdated()); put("lastDrive", store.setting("lastDrive")?.toLongOrNull()); put("driveDue", driveDue()); put("newsDue", news.due()); keeper.found()?.let { put("found", info(it)) }; put("notice", store.setting("notice"))
        put("hasKey", ai.model(Role.READ) != null); put("questions", db.count("SELECT COUNT(*) FROM question WHERE review <> 2")); put("job", status())
    }

    /** True when there is something worth keeping that has not been saved outside the phone for a week. */
    private fun driveDue(): Boolean {
        val last = store.setting("lastDrive")?.toLongOrNull() ?: 0L
        if (time - last < 7 * 86_400_000L) return false
        return db.count("SELECT COUNT(*) FROM question WHERE review = 1 AND COALESCE(reviewed, created) > $last") + db.count("SELECT COUNT(*) FROM answer WHERE time > $last") >= 20
    }

    /** Asks the AI once for a longer explanation and keeps it with the question. */
    private fun more(id: Long): JsonElement {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        q.more?.let { return JsonPrimitive(it) }
        val answer = q.answer ?: throw Refused("This question has no answer yet.")
        val model = ai.model(Role.SECOND) ?: ai.model(Role.FIRST) ?: throw AiTrouble(Trouble.NO_KEY, "Add an AI key in Settings first.")
        val text = ai.ask(model, "explain more", Answers.morePrompt(ToSolve(1, q.text, q.options), answer, q.explanation, steps = q.subject in Similar.SUBJECTS), single = true).trim().replace("**", "")
        db.run("UPDATE question SET more = ? WHERE id = ?", text, id)
        return JsonPrimitive(text)
    }

    private fun test(id: Long) = buildJsonObject {
        db.one("SELECT kind, title, created, minutes, negative, finished FROM test WHERE id = ?", id) { r ->
            put("id", id); put("kind", r.text(0)); put("title", r.text(1)); put("created", r.long(2)); put("minutes", r.intOrNull(3)); put("negative", r.real(4)); put("finished", if (r.isNull(5)) null else r.long(5)); true
        } ?: throw Refused("This test no longer exists.")
        put("now", store.now().toEpochMilli())
        putJsonArray("items") { tests.items(id).forEach { i -> add(JsonObject(shown(i.shown) + mapOf("position" to JsonPrimitive(i.position), "chosen" to (i.chosen?.let { c -> JsonPrimitive(if (i.shown.question.kind == Kind.WRITTEN) c else i.shown.order.indexOf(c)) } ?: JsonNull), "flag" to JsonPrimitive(i.flag)))) } }
        if (db.one("SELECT kind FROM test WHERE id = $id") { it.text(0) } == Tests.PAPER) tests.paperScore(id).let { s -> putJsonObject("score") { put("marks", s.first); put("full", s.second); put("marked", s.third) } }
        else tests.score(id).let { s -> putJsonObject("score") { put("right", s.right); put("wrong", s.wrong); put("skipped", s.skipped); put("marks", s.marks); putJsonArray("subjects") { s.bySubject.forEach { (c, r, n) -> addJsonObject { put("name", Subjects.find(c)?.name ?: "অন্যান্য"); put("right", r); put("total", n) } } }; putJsonArray("luck") { add(s.luck.first); add(s.luck.second) }; tests.luck().let { l -> putJsonArray("allLuck") { add(l.first); add(l.second) } } } }
    }

    private fun testChoices(made: Boolean) = buildJsonObject {
        val usable = Study.USABLE + if (made) "" else " AND q.made = 0"
        val have = db.query("SELECT COALESCE(q.subject, 'other'), COUNT(*), SUM(CASE WHEN c.question_id IS NULL THEN 1 ELSE 0 END), SUM(CASE WHEN c.lapses > 0 OR c.stability < 3 THEN 1 ELSE 0 END) FROM question q LEFT JOIN card c ON c.question_id = q.id WHERE $usable GROUP BY 1") { listOf(it.text(0)!!, it.int(1), it.int(2), it.int(3)) }
        putJsonArray("subjects") { Subjects.all.forEach { s -> have.firstOrNull { it[0] == s.code }?.let { h -> addJsonObject { put("code", s.code); put("name", s.name); put("count", h[1] as Int) } } } }
        put("all", have.sumOf { it[1] as Int }); put("unseen", have.sumOf { it[2] as Int }); put("weak", have.sumOf { it[3] as Int })
        putJsonArray("exams") { db.query("SELECT e.id, e.name, e.post, e.year, COUNT(DISTINCT q.id) FROM exam e JOIN seen s ON s.exam_id = e.id JOIN question q ON q.id = s.question_id WHERE e.named = 1 AND $usable GROUP BY e.id ORDER BY 5 DESC LIMIT 60") { buildJsonObject { put("id", it.long(0)); put("title", title(ExamHeading(it.text(1)!!, it.text(2), it.intOrNull(3)))); put("count", it.int(4)) } }.forEach { add(it) } }
        put("made", db.count("SELECT COUNT(*) FROM question q WHERE ${Study.USABLE} AND q.made = 1")); put("papers", study.mix.paperCount())
        put("open", tests.openOne("model"))
        putJsonArray("past") { db.query("SELECT id, title, created FROM test WHERE kind = 'model' AND finished IS NOT NULL ORDER BY id DESC LIMIT 20") { Triple(it.long(0), it.text(1), it.long(2)) }.forEach { (id, t, c) -> tests.score(id).let { s -> addJsonObject { put("id", id); put("title", t); put("time", c); put("right", s.right); put("total", s.right + s.wrong + s.skipped); put("marks", s.marks) } } } }
    }

    private fun progress() = buildJsonObject {
        val t = study.today(); val s = study.streak()
        put("day", t); put("streak", s.length); put("best", s.best); put("spare", s.spare); put("daysStudied", s.marks.values.count { it == DayMark.KEPT || it == DayMark.COMPLETE }); put("answers", db.count("SELECT COUNT(*) FROM answer WHERE mode <> 'again'"))
        putJsonObject("marks") { s.marks.filterKeys { it > t - 400 }.forEach { (d, m) -> put(d.toString(), m.name) } }
        putJsonObject("counts") { db.query("SELECT day, COUNT(*) FROM answer WHERE mode <> 'again' AND day > ${t - 400} GROUP BY day") { it.long(0).toString() to it.int(1) }.forEach { put(it.first, it.second) } }
        val cards = db.query("SELECT COALESCE(q.subject, 'other'), c.stability, c.last FROM card c JOIN question q ON q.id = c.question_id WHERE ${Study.USABLE}") { it.text(0)!! to Fsrs.recall(t - it.long(2), it.real(1)) }.groupBy({ it.first }, { it.second })
        val all = db.query("SELECT COALESCE(q.subject, 'other'), COUNT(*) FROM question q WHERE ${Study.USABLE} GROUP BY 1") { it.text(0)!! to it.int(1) }.toMap()
        val right = db.query("SELECT COALESCE(q.subject, 'other'), COUNT(*), SUM(a.correct) FROM answer a JOIN question q ON q.id = a.question_id WHERE a.mode <> 'again' AND a.day > ${t - 30} GROUP BY 1") { Triple(it.text(0)!!, it.int(1), it.int(2)) }.associateBy { it.first }
        putJsonArray("subjects") { Subjects.all.filter { it.code in all }.forEach { x -> addJsonObject { put("code", x.code); put("name", x.name); put("all", all.getValue(x.code)); put("met", cards[x.code]?.size ?: 0); put("known", cards[x.code]?.sum() ?: 0.0); put("asked", right[x.code]?.second ?: 0); put("right", right[x.code]?.third ?: 0) } } }
        put("all", all.values.sum()); put("met", cards.values.sumOf { it.size }); put("known", cards.values.sumOf { it.sum() })
        // Notes, words and written questions are counted apart: they are no exam questions with options.
        val own = db.query("SELECT c.stability, c.last FROM card c JOIN question q ON q.id = c.question_id WHERE ${Study.LEARN} AND q.kind <> 'mcq'") { Fsrs.recall(t - it.long(1), it.real(0)) }
        putJsonObject("own") { put("all", db.count("SELECT COUNT(*) FROM question q WHERE ${Study.LEARN} AND q.kind <> 'mcq'")); put("met", own.size); put("known", own.sum()) }
        putJsonArray("weak") { db.query("SELECT q.subject, q.topic, COUNT(*), SUM(a.correct) FROM answer a JOIN question q ON q.id = a.question_id WHERE a.mode <> 'again' AND a.day > ${t - 45} AND q.topic IS NOT NULL GROUP BY 1, 2 HAVING COUNT(*) >= 5 AND SUM(a.correct) * 1.0 / COUNT(*) < 0.7 ORDER BY SUM(a.correct) * 1.0 / COUNT(*) LIMIT 5") { buildJsonObject { put("code", it.text(0)); put("subject", Subjects.find(it.text(0))?.name); put("topic", it.text(1)); put("asked", it.int(2)); put("right", it.int(3)) } }.forEach { add(it) } }
        putJsonArray("ahead") { for (d in t..t + 6) add(db.count(if (d == t) "SELECT COUNT(*) FROM card WHERE hold = 0 AND due <= $d AND last < $d" else "SELECT COUNT(*) FROM card WHERE hold = 0 AND due = $d")) }
        fun week(from: Long, to: Long) = db.one("SELECT COUNT(*), COALESCE(SUM(correct), 0), COALESCE(SUM(ms), 0), COUNT(DISTINCT day) FROM answer WHERE mode <> 'again' AND day BETWEEN $from AND $to") { buildJsonObject { put("answers", it.int(0)); put("right", it.int(1)); put("minutes", it.long(2) / 60000); put("days", it.int(3)) } }!!
        put("week", week(t - 6, t)); put("before", week(t - 13, t - 7))
    }

    // ---- settings ----

    private fun settings() = buildJsonObject {
        putJsonArray("keys") { ai.data.companies.forEach { c -> addJsonObject { put("provider", c.id); put("name", c.name); put("page", c.keys); if (AiData.KNOWN.none { it.id == c.id }) put("address", c.address); put("end", keys.get(c.id)?.takeIf { it.isNotBlank() }?.takeLast(4)) } } }
        putJsonObject("ai") { put("date", ai.data.date); put("back", update.canGoBack()); put("jobs", update.now()) }
        put("limit", ai.monthlyLimit()); put("spent", ai.spentThisMonth())
        study.goals().let { g -> putJsonObject("goals") { put("new", g.fresh); put("test", g.test); put("cap", g.cap); put("desk", g.desk) } }
        putJsonObject("own") { listOf("exam.name", "exam.date", "remind.time", "remind.on", "pop.on", "pop.from", "pop.to", "review.hide", "start.done", "ask.app", "ask.told", "mark.told", "seen.version", "listen.rate", "listen.gap").forEach { put(it, store.setting(it)) } }
        put("usual", remindTime().toString()); put("pausedUntil", study.pausedUntil())
        putJsonArray("usage") {
            db.query("SELECT model, provider, COUNT(*), SUM(cost) FROM usage WHERE time >= ? GROUP BY model, provider ORDER BY 4 DESC, 3 DESC", store.now().minusSeconds(30L * 86400).toEpochMilli()) {
                buildJsonObject { put("model", it.text(0)); put("provider", it.text(1)); put("requests", it.int(2)); put("cost", it.real(3)) }
            }.forEach { add(it) }
        }
        put("freeToday", db.count("SELECT COUNT(*) FROM usage WHERE provider = 'gemini' AND time >= ?", Budget.nextFreeReset(store.now()).minusSeconds(86400).toEpochMilli()))
        putJsonArray("subjects") { Subjects.all.forEach { s -> addJsonObject { put("code", s.code); put("name", s.name); putJsonArray("topics") { s.topics.forEach { add(it) } } } } }
        for (k in listOf("lastBackup", "lastOutside", "lastDrive")) put(k, store.setting(k)?.toLongOrNull())
        put("questions", db.count("SELECT COUNT(*) FROM question")); put("answers", db.count("SELECT COUNT(*) FROM answer"))
    }

    /** The chosen reminder time, else the usual hour of study, else 8 in the evening. */
    fun remindTime(): java.time.LocalTime {
        val zone = java.time.ZoneId.systemDefault()
        val firsts = db.query("SELECT MIN(time) FROM answer WHERE mode NOT IN ('again', 'popup') GROUP BY day ORDER BY day DESC LIMIT 14") { java.time.Instant.ofEpochMilli(it.long(0)).atZone(zone).toLocalTime() }
        return Nudges.parse(store.setting("remind.time"), Nudges.usual(firsts) ?: java.time.LocalTime.of(20, 0))
    }

    /** What the reminders and the home screen widget need to know. */
    fun nudgeState(): NudgeState {
        val p = study.plan(); val s = study.streak()
        return NudgeState(p.work >= Streak.LEAST, p.complete, study.popupsLeft(), p.away, db.count("SELECT COUNT(*) FROM question WHERE review < 2") > 0 && store.setting("remind.on") != "0", study.pausedUntil() != null, remindTime(),
            Nudges.parse(store.setting("pop.from"), java.time.LocalTime.of(9, 0)), Nudges.parse(store.setting("pop.to"), java.time.LocalTime.of(22, 0))).also { lastStreak = s }
    }
    @Volatile var lastStreak: StreakState? = null; private set

    /** Returns when the change starts, if the strong lock holds it for a day. */
    private fun setOne(a: JsonObject): Long? {
        val name = a.str("name"); val value = a["value"].text()?.trim()
        fun guarded(v: String) = gate.change(buildJsonObject { put("f", name); put("v", v) })
        when {
            name.startsWith("goal.") && name in Gate.OUTSIDE -> return guarded((value?.toIntOrNull()?.takeIf { it in 0..300 } ?: throw Refused("Write a number.")).toString())
            name == "pop.on" -> return guarded(value.orEmpty())
            name in setOf("exam.name", "exam.date", "remind.time", "remind.on", "pop.from", "pop.to", "review.hide", "start.done", "ask.app", "ask.told", "mark.told", "seen.version", "listen.rate", "listen.gap") -> store.set(name, value?.ifEmpty { null })
            name == "limit" -> store.set(name, (value?.toDoubleOrNull()?.takeIf { it >= 0 } ?: throw Refused("Write the limit as a number.")).toString())
            name.startsWith("model.") && Role.entries.any { name == "model.$it" } -> store.set(name, value?.ifEmpty { null }?.also { m -> Model.of(m)?.takeIf { ai.data.company(it.provider) != null } ?: throw Refused("Choose a company and write the model’s name.") })
            else -> throw Refused("Unknown setting.")
        }
        return null
    }

    /** One key per provider. When a list is given, only the first is used, because Google's terms forbid getting round its limits with many keys. */
    private fun importKeys(text: String): JsonElement {
        val o = Reading.jsonIn(text) ?: throw Refused("This is not a keys file. It should look like {\"gemini\": \"your-key\", \"openrouter\": \"\"}.")
        var extra = 0
        val saved = mutableListOf<String>()
        for (p in ai.data.companies.map { it.id }) {
            val all = when (val v = o[p]) { is JsonArray -> v.mapNotNull { it.text() }; else -> listOfNotNull(v.text()) }.map { it.trim() }.filter { it.isNotEmpty() }
            if (all.isEmpty()) continue
            keys.set(p, all.first()); saved += p; extra += all.size - 1
        }
        if (saved.isEmpty()) throw Refused("No key was found in this file. The names can be: ${ai.data.companies.joinToString(", ") { it.id }}.")
        return buildJsonObject { putJsonArray("saved") { saved.forEach { add(it) } }; put("extra", extra) }
    }

    /** Lets one AI of the company answer, so it is sure that the key works. */
    private fun testKey(provider: String): JsonElement {
        val from = if (provider.startsWith("gemini")) "google" else provider
        val model = Role.entries.mapNotNull { ai.model(it) }.firstOrNull { it.provider == provider } ?: ai.data.offers.firstOrNull { it.company == from }?.let { Model(provider, it.name) } ?: throw Refused("The app knows no model of this company.")
        ai.ask(model, "test", "Reply with the word OK.", single = true)
        return buildJsonObject { put("model", model.name) }
    }
}
