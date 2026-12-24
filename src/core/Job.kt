package com.israk.jobprep.core

import kotlinx.serialization.json.*

data class Progress(
    val running: Boolean = false, val stage: String = "", val done: Int = 0, val total: Int = 0, val message: String? = null,
    val added: Int = 0, val known: Int = 0
)

/** Reads the chosen pages, stores new questions and checks every answer. Safe to stop and continue at any point. */
class Job(private val store: Store, private val ai: Ai, private val files: Files) {
    private val db = store.db
    @Volatile var progress = Progress(); private set
    private var worker: Thread? = null
    private val warnings = LinkedHashSet<String>()

    companion object {
        const val BATCH = 20
        private const val TEXT_PER_REQUEST = 5000
        private const val LIVE = "q.kind = 'mcq' AND q.checked = 0 AND q.review <> 2 AND q.status <> 'INCOMPLETE'"
        private const val CROPS = 4
    }

    fun waitingPages() = db.count("SELECT COUNT(*) FROM page WHERE state = 'queue'")
    fun waitingChecks() = db.count("SELECT COUNT(*) FROM question q WHERE $LIVE")
    fun waitingLooks() = db.count("SELECT COUNT(*) FROM question WHERE reread = 1")

    @Synchronized fun start(done: () -> Unit = {}) {
        if (worker?.isAlive == true) return
        ai.stop = false
        warnings.clear()
        progress = Progress(running = true, stage = "Starting")
        worker = Thread {
            val end = try { work(); null } catch (e: AiTrouble) { explain(e) } catch (e: Exception) { "Something went wrong: ${e.message ?: e.javaClass.simpleName}" }
            progress = progress.copy(running = false, stage = if (end == null) "Finished" else "Stopped", message = (listOfNotNull(end) + warnings).joinToString("\n").ifEmpty { null })
            done()
        }.also { it.name = "import"; it.start() }
    }

    fun pause() { ai.stop = true }
    fun join() { worker?.join() }

    private fun explain(e: AiTrouble): String = when (e.kind) {
        Trouble.STOPPED -> "Paused. Everything done so far is saved."
        Trouble.DAILY_LIMIT -> e.message + " It starts again at " + java.time.format.DateTimeFormatter.ofPattern("h:mm a").withZone(java.time.ZoneId.systemDefault()).format(Budget.nextFreeReset(store.now())) + ". Everything done so far is saved."
        Trouble.NO_KEY -> "Add an AI key in Settings first."
        else -> e.message + " Everything done so far is saved."
    }

    private fun work() {
        readPages()
        nameExams()
        lookAgain()
        check()
    }

    // ---- reading ----

    private fun readPages() {
        val total = waitingPages()
        var done = 0
        while (true) {
            val page = store.pages("state = 'queue' ORDER BY id LIMIT 1").firstOrNull() ?: break
            val model = ai.model(Role.READ) ?: throw AiTrouble(Trouble.NO_KEY, "")
            progress = progress.copy(stage = "Reading pages", done = done, total = total)
            val together = if (page.mode == "text") textRun(page) else listOf(page)
            try { readTogether(model, together) } catch (e: AiTrouble) {
                if (e.kind != Trouble.OTHER) throw e
                fail(together, e.message!!)
            }
            done += together.size
        }
    }

    private fun fail(pages: List<Page>, why: String) = pages.forEach { db.run("UPDATE page SET state = 'fail', problem = ? WHERE id = ?", why, it.id) }

    /** Neighbouring PDF pages with exact text are read in one request. */
    private fun textRun(first: Page): List<Page> {
        val next = store.pages("state = 'queue' AND mode = 'text' AND file_id = ? AND batch_id = ? AND id >= ? ORDER BY id LIMIT 4", first.file, first.batch, first.id)
        var size = 0
        return next.takeWhile { size += it.text.length; size <= TEXT_PER_REQUEST || it.id == first.id }
    }

    private fun readTogether(model: Model, pages: List<Page>) {
        val first = pages.first()
        val images = pages.flatMap { p -> (0 until p.images).mapNotNull { files.read(picture(p.id, it)) } }
        if (first.mode != "text" && images.isEmpty()) return fail(pages, "The picture of this page is missing.")
        val prompt = if (first.mode == "text") Reading.textPrompt(pages.map { it.text }, after(pages.last())) else Reading.prompt
        var result: ReadPage? = null
        for (attempt in 1..2) { result = Reading.parse(ai.ask(model, "read", prompt, images, fine = first.mode != "text")); if (result != null) break }
        if (result == null) return fail(pages, "The AI's reply for this page could not be understood.")
        val offline = if (pages.all { it.whole }) pages.map { it.text } else emptyList()
        val looked = secondLook(result.questions, images, offline, model, exact = first.mode == "text")
        val grams = pages.map { BanglaText.grams(it.text, 4) }
        db.together {
            var added = 0; var known = 0
            for ((q, doubt, unsure) in looked) {
                if (q.question.isBlank() && q.options.all { it.isBlank() }) continue
                val home = if (pages.size == 1) first else BanglaText.grams(q.question + q.options.joinToString(" "), 4).let { g -> pages[grams.indices.maxByOrNull { i -> g.count { x -> x in grams[i] } }!!] }
                when (store.add(q, home, doubt, unsure)) { is Store.Added.New -> added++; is Store.Added.Known -> known++ }
            }
            pages.forEach { store.locate(it.id) }
            val h = result.heading?.let { heading(it).toString() }
            pages.forEachIndexed { i, p -> db.run("UPDATE page SET state = 'done', problem = NULL, heading = ?, book = ?, book_page = ? WHERE id = ?", if (i == 0) h else null, result.book, if (i == 0) result.bookPage else null, p.id) }
            progress = progress.copy(added = progress.added + added, known = progress.known + known)
        }
    }

    private fun after(last: Page): String? = store.pages("file_id = ? AND batch_id = ? AND mode = 'text' AND id > ? ORDER BY id LIMIT 1", last.file, last.batch, last.id).firstOrNull()?.text?.take(500)

    /** Returns each question with the words nobody else could confirm, and the other reading when two readings still differ. */
    private fun secondLook(read: List<ReadQuestion>, images: List<ByteArray>, offline: List<String>, reader: Model, exact: Boolean): List<Triple<ReadQuestion, String?, String?>> {
        fun words(q: ReadQuestion) = Misread.unseenWords(q.question, q.options, offline).takeIf { offline.isNotEmpty() && it.isNotEmpty() }?.packed()
        val flagged = read.withIndex().filter { (_, q) -> q.question.isNotBlank() && (offline.isEmpty() || if (exact) Misread.unseenWords(q.question, q.options, offline).isNotEmpty() else Misread.needsSecondLook(q.question, q.options, offline)) }
        val eyes = ai.model(Role.LOOK)?.takeIf { it != reader }
        val again: Map<Int, ReadQuestion> = if (flagged.isEmpty() || eyes == null) emptyMap() else try {
            Reading.parse(ai.ask(eyes, "look again", Reading.againPrompt(flagged.map { it.index + 1 to it.value }), images))?.questions.orEmpty().mapNotNull { q -> q.number?.let { it - 1 to q } }.toMap()
        } catch (e: AiTrouble) {
            if (e.kind == Trouble.STOPPED) throw e
            warnings += "Second reading skipped for some questions: " + e.message
            emptyMap()
        }
        return read.mapIndexed { i, q ->
            val b = again[i]
            when {
                exact && Misread.unseenWords(q.question, q.options, offline).isEmpty() -> Triple(q, null, null)
                b == null -> Triple(q, words(q), if (Misread.identicalOptions(q.options)) buildJsonObject { put("q", q.question); put("o", q.options.packed()) }.toString() else null)
                Misread.agree(q.question, q.options, b.question, b.options) && !Misread.identicalOptions(q.options) -> Triple(q, null, null)
                else -> {
                    val m = Misread.merge(q.question, q.options, b.question, b.options, offline)
                    val fixed = q.copy(question = m.question, options = m.options)
                    if (m.sure) Triple(fixed, null, null) else Triple(fixed, words(fixed), buildJsonObject { put("q", b.question); put("o", b.options.packed()) }.toString())
                }
            }
        }
    }

    /** Reads chosen questions once more, each from its own enlarged picture. */
    private fun lookAgain() {
        val total = waitingLooks()
        var done = 0
        while (true) {
            val batch = store.questions("WHERE q.reread = 1 ORDER BY q.id LIMIT $CROPS")
            if (batch.isEmpty()) break
            progress = progress.copy(stage = "Reading pictures again", done = done, total = total)
            val shown = batch.mapNotNull { q -> files.read(crop(q.id))?.let { q to it } }
            if (shown.isNotEmpty()) {
                val eyes = ai.model(Role.LOOK) ?: ai.model(Role.READ) ?: throw AiTrouble(Trouble.NO_KEY, "")
                val read = Reading.parse(ai.ask(eyes, "look again", Reading.cropPrompt(shown.size), shown.map { it.second }))?.questions.orEmpty().mapNotNull { q -> q.number?.let { it to q } }.toMap()
                if (read.isEmpty()) warnings += "Some pictures could not be read again."
                db.together { shown.forEachIndexed { i, (q, _) -> read[i + 1]?.let { compare(q, it) } } }
            }
            db.together { batch.forEach { db.run("UPDATE question SET reread = 0 WHERE id = ?", it.id); files.delete(crop(it.id)) } }
            done += batch.size
        }
    }

    private fun compare(q: Question, seen: ReadQuestion) {
        val same = Misread.agree(q.text, q.options, seen.question, seen.options)
        val note = if (same) "Read again from the picture: the same text." else "Read again from the picture: the text differs."
        db.run("UPDATE question SET doubt = ?, note = ? WHERE id = ?", if (same) null else buildJsonObject { put("q", seen.question); put("o", seen.options.packed()) }.toString(), note, q.id)
        if (seen.explanation != null && (q.explanation == null || q.source == "ai")) db.run("UPDATE question SET explanation = ?, source = 'printed', checked = 0 WHERE id = ?", seen.explanation, q.id)
    }

    // ---- exams ----

    private fun nameExams() {
        for (batch in db.query("SELECT id FROM batch b WHERE grouped = 0 AND NOT EXISTS (SELECT 1 FROM page p WHERE p.batch_id = b.id AND p.state IN ('queue', 'wait'))") { it.long(0) }) {
            val pages = store.pages("batch_id = ? AND state = 'done' ORDER BY id", batch)
            val onPage = pages.map { p -> db.query("SELECT question_id, number FROM seen WHERE page_id = ? AND exam_id IS NULL ORDER BY rowid", p.id) { it.long(0) to it.intOrNull(1) } }
            val input = pages.mapIndexed { i, p -> PageNumbers(db.one("SELECT heading FROM page WHERE id = ?", p.id) { it.text(0) }?.let(::heading), onPage[i].map { it.second }, p.file) }
            db.together {
                val groups = Exams.group(input)
                for (g in groups) {
                    val files = g.questions.map { pages[it.first].file }.distinct()
                    val silent = files.size == 1 && input.none { it.file == files[0] && it.heading != null }
                    val guess = if (g.heading == null && silent) db.one("SELECT name FROM file WHERE id = ?", files[0]) { it.text(0) }?.let(Exams::fromFileName) else null
                    val exam = when { g.heading != null -> store.examFor(g.heading); guess != null -> store.examFor(ExamHeading(guess, null, null, null, null, null)); else -> store.unnamedExam() }
                    for ((p, i) in g.questions) db.run("UPDATE seen SET exam_id = ? WHERE question_id = ? AND page_id = ?", exam, onPage[p][i].first, pages[p].id)
                }
                db.run("UPDATE batch SET grouped = 1 WHERE id = ?", batch)
            }
        }
    }

    // ---- answers ----

    private fun check() {
        val total = waitingChecks()
        if (total == 0) return
        progress = progress.copy(stage = "Checking answers", done = 0, total = total)
        val first = ai.model(Role.FIRST) ?: throw AiTrouble(Trouble.NO_KEY, "")
        while (true) {
            val batch = store.questions("WHERE $LIVE ORDER BY q.id LIMIT $BATCH")
            if (batch.isEmpty()) break
            vote(Role.FIRST, first, batch)
            val second = ai.model(Role.SECOND)
            // A free second AI has few requests a day, so it only gets questions the first one did not settle.
            val forSecond = if (second == null || second.provider != "gemini") batch else batch.filter { q -> Answers.needsStronger(q.printed, votes(q)[Role.FIRST], null) || q.printed == PrintedKey.Missing }
            if (second != null) optional { vote(Role.SECOND, second, forSecond) }
            val judge = ai.model(Role.JUDGE)
            val split = batch.filter { q -> votes(q).let { Answers.needsStronger(q.printed, it[Role.FIRST], it[Role.SECOND]) } }
            if (judge != null && split.isNotEmpty()) optional { vote(Role.JUDGE, judge, split) }
            settle(batch, first)
            progress = progress.copy(done = total - waitingChecks())
        }
    }

    private fun optional(block: () -> Unit) = try { block() } catch (e: AiTrouble) {
        if (e.kind == Trouble.STOPPED || e.kind == Trouble.BUDGET || e.kind == Trouble.NETWORK) throw e
        warnings += "Some answers were checked by one AI only: " + e.message
        Unit
    }

    private fun votes(q: Question): Map<Role, Solved> = db.query("SELECT role, option, reason FROM vote WHERE question_id = ?", q.id) { Role.valueOf(it.text(0)!!) to Solved(it.intOrNull(1), it.text(2).orEmpty()) }.toMap()

    private fun vote(role: Role, model: Model, questions: List<Question>) {
        val open = questions.filter { role !in votes(it) }
        val (drawn, plain) = open.partition { it.picture }
        if (plain.isNotEmpty()) {
            val items = plain.mapIndexed { i, q -> ToSolve(i + 1, q.text, q.options) }
            var solved = Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(items)), items)
            if (solved.size < items.size) {
                val rest = items.filter { it.id !in solved }
                solved = solved + Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(rest)), rest)
            }
            if (solved.isEmpty()) throw AiTrouble(Trouble.OTHER, "${model.name} sent answers that could not be understood.")
            save(role, model, plain, solved)
        }
        for (q in drawn) {
            val images = q.pageId?.let { p -> store.pages("id = ?", p).firstOrNull()?.let { page -> (0 until page.images).mapNotNull { files.read(picture(p, it)) } } }.orEmpty()
            val items = listOf(ToSolve(1, q.text, q.options))
            save(role, model, listOf(q), Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(items) + "The question needs a drawing or chart. Find it on the page in the images.\n", images), items))
        }
    }

    private fun save(role: Role, model: Model, questions: List<Question>, solved: Map<Int, Solved>) = db.together {
        questions.forEachIndexed { i, q ->
            val s = solved[i + 1] ?: return@forEachIndexed
            db.run("INSERT OR REPLACE INTO vote(question_id, role, model, option, reason) VALUES(?,?,?,?,?)", q.id, role.name, model.name, s.option, s.reason)
            if (s.subject != null && q.subject == null && role == Role.FIRST) db.run("UPDATE question SET subject = ?, topic = ? WHERE id = ?", s.subject, s.topic, q.id)
        }
    }

    private fun settle(batch: List<Question>, checker: Model) {
        val decided = batch.map { q -> val v = votes(q); Triple(q, v, Answers.decide(q.printed.let { if (it is PrintedKey.Option && it.index >= q.options.size) PrintedKey.Missing else it }, v[Role.FIRST], v[Role.SECOND], v[Role.JUDGE])) }
        val toCheck = decided.filter { (q, _, d) -> q.explanation != null && q.source == "printed" && d.answer != null && d.status != Status.NEEDS_REVIEW }
        val items = toCheck.mapIndexed { i, (q, _, d) -> Triple(ToSolve(i + 1, q.text, q.options), d.answer!!, q.explanation!!) }
        val checks = if (items.isEmpty()) emptyMap() else Answers.parseExplanations(ai.ask(checker, "explanations", Answers.explanationPrompt(items)))
        val byQuestion = toCheck.mapIndexed { i, t -> t.first.id to checks[i + 1] }.toMap()
        db.together {
            for ((q, v, d) in decided) {
                var text = q.explanation; var source = q.source; var old = q.old
                val c = byQuestion[q.id]
                if (c != null && !c.ok && c.better != null) { old = q.explanation; text = c.better; source = "fixed" }
                if (text == null && d.answer != null) v.values.firstOrNull { it.option == d.answer && it.reason.isNotBlank() }?.let { text = it.reason; source = "ai" }
                val note = listOfNotNull(d.note, c?.problem?.let { "Printed explanation corrected: $it" }?.takeIf { source == "fixed" }).joinToString(" ")
                db.run("UPDATE question SET answer = ?, status = ?, note = ?, explanation = ?, source = ?, old_explanation = ?, subject = COALESCE(subject, 'other'), checked = 1 WHERE id = ?", d.answer, d.status.name, note, text, source, old, q.id)
            }
        }
    }

    private fun heading(h: ExamHeading) = buildJsonObject { put("name", h.name); put("post", h.post); put("year", h.year); put("date", h.date); put("minutes", h.minutes); put("marks", h.marks) }
    private fun heading(s: String): ExamHeading? = Reading.jsonIn(s)?.let { Reading.heading(it) }
}
