package com.israk.jobprep.core

import kotlinx.serialization.json.*

data class Progress(
    val running: Boolean = false, val stage: String = "", val done: Int = 0, val total: Int = 0, val message: String? = null,
    val added: Int = 0, val known: Int = 0, val trouble: Trouble? = null
)

/** What the AIs say about one question when they are asked again. [same]: most of them give the stored answer. */
class Verdict(val same: Boolean, val stored: Int?, val votes: List<Triple<String, Int?, String>>)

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
        private const val SORT = 40
        /** Settled questions that nobody has filed, or whose answer nobody has judged as lasting. */
        private const val UNSORTED = "q.review <> 2 AND q.status <> 'INCOMPLETE' AND (q.kind = 'written' OR q.checked = 1) AND (q.subject IS NULL OR q.changes IS NULL)"
    }

    fun waitingPages() = db.count("SELECT COUNT(*) FROM page WHERE state = 'queue'")
    fun waitingChecks() = db.count("SELECT COUNT(*) FROM question q WHERE $LIVE")
    fun waitingLooks() = db.count("SELECT COUNT(*) FROM question WHERE reread = 1")
    fun withoutSubject() = db.count("SELECT COUNT(*) FROM question q WHERE $UNSORTED AND q.subject IS NULL")

    @Synchronized fun start(done: () -> Unit = {}) {
        if (worker?.isAlive == true) return
        ai.stop = false
        warnings.clear()
        progress = Progress(running = true, stage = "Starting")
        worker = Thread {
            var kind: Trouble? = null
            val end = try { work(); null } catch (e: AiTrouble) { kind = e.kind; explain(e) } catch (e: Exception) { "Something went wrong: ${e.message ?: e.javaClass.simpleName}" }
            progress = progress.copy(running = false, trouble = kind, stage = if (end == null) "Finished" else if (kind == Trouble.STOPPED) "Paused" else "Stopped", message = (listOfNotNull(end) + warnings).joinToString("\n").ifEmpty { null })
            done()
        }.also { it.name = "import"; it.start() }
    }

    fun pause() { ai.stop = true }
    fun join() { worker?.join() }

    private fun explain(e: AiTrouble): String = when (e.kind) {
        Trouble.STOPPED -> "Everything done so far is saved. Continue whenever you like."
        Trouble.DAILY_LIMIT -> e.message + " It starts again at " + java.time.format.DateTimeFormatter.ofPattern("h:mm a").withZone(java.time.ZoneId.systemDefault()).format(Budget.nextFreeReset(store.now())) + ". Everything done so far is saved."
        Trouble.NO_KEY -> "Add an AI key in Settings first."
        else -> e.message + " Everything done so far is saved."
    }

    private fun work() {
        readPages()
        nameExams()
        lookAgain()
        check()
        sort()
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
            pages.forEachIndexed { i, p -> db.run("UPDATE page SET state = 'done', problem = NULL, heading = ? WHERE id = ?", if (i == 0) h else null, p.id) }
            progress = progress.copy(added = progress.added + added, known = progress.known + known)
        }
    }

    /** How the next page begins, so a question that runs over the page break can be finished. */
    private fun after(last: Page): String? = (last.next ?: store.pages("file_id = ? AND mode = 'text' AND no = ? ORDER BY id DESC LIMIT 1", last.file, last.no + 1).firstOrNull()?.text)?.take(500)

    /** Returns each question with the words nobody else could confirm, and the other reading when two readings still differ. */
    private fun secondLook(read: List<ReadQuestion>, images: List<ByteArray>, offline: List<String>, reader: Model, exact: Boolean): List<Triple<ReadQuestion, String?, String?>> {
        fun words(q: ReadQuestion) = if (offline.isEmpty()) Misread.NOT_COMPARED else Misread.unseenWords(q.question, q.options, offline).ifEmpty { null }?.packed()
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

    private class OnPage(val question: Long, val number: Int?, val exam: Long?)

    /**
     * Finds out which exam each question belongs to. The parts of one PDF may be read on different days, so all its finished pages
     * are looked at together, and the later part takes over the exam of the earlier one.
     */
    private fun nameExams() {
        for (batch in db.query("SELECT id FROM batch b WHERE grouped = 0 AND NOT EXISTS (SELECT 1 FROM page p WHERE p.batch_id = b.id AND p.state IN ('queue', 'wait'))") { it.long(0) }) {
            val mine = store.pages("batch_id = ? AND state = 'done' ORDER BY id", batch)
            val pdfs = mine.map { it.file }.distinct().filter { f -> db.one("SELECT kind FROM file WHERE id = ?", f) { it.text(0) } == "pdf" }.toSet()
            val pages = mine.map { it.file }.distinct().flatMap { f ->
                // A page that was read twice counts once, with its newest reading.
                if (f in pdfs) store.pages("file_id = ? AND state = 'done' ORDER BY no, part, id", f).associateBy { it.no to it.part }.values else mine.filter { it.file == f }
            }
            val onPage = pages.map { p -> db.query("SELECT question_id, number, exam_id FROM seen WHERE page_id = ? ORDER BY rowid", p.id) { OnPage(it.long(0), it.intOrNull(1), if (it.isNull(2)) null else it.long(2)) } }
            val input = pages.mapIndexed { i, p -> PageNumbers(db.one("SELECT heading FROM page WHERE id = ?", p.id) { it.text(0) }?.let(::heading), onPage[i].map { it.number }, p.file) }
            db.together {
                val named = store.exams().filter { it.named }.map { it.id }.toSet()
                for (g in Exams.group(input)) {
                    val of = g.questions.map { (p, i) -> onPage[p][i] }
                    if (of.all { it.exam != null && it.exam in named }) continue
                    val had = of.mapNotNull { it.exam }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
                    val files = g.questions.map { pages[it.first].file }.distinct()
                    val silent = files.size == 1 && input.none { it.file == files[0] && it.heading != null }
                    val guess = if (g.heading == null && silent) db.one("SELECT name FROM file WHERE id = ?", files[0]) { it.text(0) }?.let(Exams::fromFileName) else null
                    val exam = had.firstOrNull { it in named } ?: when { g.heading != null -> store.examFor(g.heading); guess != null -> store.examFor(ExamHeading(guess)); else -> had.firstOrNull() ?: store.unnamedExam() }
                    for ((p, i) in g.questions) onPage[p][i].let { q -> if (q.exam == null || q.exam !in named) db.run("UPDATE seen SET exam_id = ? WHERE question_id = ? AND page_id = ?", exam, q.question, pages[p].id) }
                }
                db.run("DELETE FROM exam WHERE id NOT IN (SELECT exam_id FROM seen WHERE exam_id IS NOT NULL)")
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
            val forSecond = if (second == null || !ai.free(second)) batch else batch.filter { q -> Answers.needsStronger(q.printed, votes(q)[Role.FIRST], null) || q.printed == PrintedKey.Missing }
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

    private fun votes(q: Question): Map<Role, Solved> = db.query("SELECT role, option, reason, subject, topic, changes FROM vote WHERE question_id = ?", q.id) { Role.valueOf(it.text(0)!!) to Solved(it.intOrNull(1), it.text(2).orEmpty(), it.text(3), it.text(4), it.intOrNull(5)?.let { c -> c == 1 }) }.toMap()

    private fun vote(role: Role, model: Model, questions: List<Question>, single: Boolean = false) {
        val open = questions.filter { role !in votes(it) }
        val (drawn, plain) = open.partition { it.picture }
        if (plain.isNotEmpty()) {
            val items = plain.mapIndexed { i, q -> ToSolve(i + 1, q.text, q.options) }
            var solved = Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(items), single = single), items)
            if (solved.size < items.size) {
                val rest = items.filter { it.id !in solved }
                solved = solved + Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(rest), single = single), rest)
            }
            if (solved.isEmpty()) throw AiTrouble(Trouble.OTHER, "${model.name} sent answers that could not be understood.")
            save(role, model, plain, solved)
        }
        for (q in drawn) {
            val images = q.pageId?.let { p -> store.pages("id = ?", p).firstOrNull()?.let { page -> (0 until page.images).mapNotNull { files.read(picture(p, it)) } } }.orEmpty()
            val items = listOf(ToSolve(1, q.text, q.options))
            save(role, model, listOf(q), Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(items) + "The question needs a drawing or chart. Find it on the page in the images.\n", images, single = single), items))
        }
    }

    private fun save(role: Role, model: Model, questions: List<Question>, solved: Map<Int, Solved>) = db.together {
        questions.forEachIndexed { i, q ->
            val s = solved[i + 1] ?: return@forEachIndexed
            db.run("INSERT OR REPLACE INTO vote(question_id, role, model, option, reason, subject, topic, changes) VALUES(?,?,?,?,?,?,?,?)", q.id, role.name, model.name, s.option, s.reason, s.subject, s.topic, s.changes?.let { if (it) 1 else 0 })
        }
    }

    /** Files a question by what the AIs said, unless the person chose the subject. */
    private fun file(q: Question, said: List<Filed>) {
        val changes = said.mapNotNull { it.changes }
        if (changes.isNotEmpty()) db.run("UPDATE question SET changes = ? WHERE id = ?", if (changes.any { it }) 1 else 0, q.id)
        if (q.mine) return
        val subject = Subjects.settle(said.mapNotNull { it.subject }, Subjects.language(q.text, q.options)) ?: return
        val topic = said.firstOrNull { it.subject == subject && it.topic != null }?.topic ?: q.topic.takeIf { subject == q.subject }
        db.run("UPDATE question SET subject = ?, topic = ? WHERE id = ?", subject, topic, q.id)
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
                db.run("UPDATE question SET answer = ?, status = ?, note = ?, explanation = ?, source = ?, old_explanation = ?, checked = 1 WHERE id = ?", d.answer, d.status.name, note, text, source, old, q.id)
                file(q, v.values.map { Filed(it.subject, it.topic, it.changes) })
            }
        }
    }

    // ---- subjects ----

    /** Files what is still without a subject, and marks answers that can change with time. Cheap: many questions fit into one request. */
    private fun sort() {
        val ids = db.query("SELECT q.id FROM question q WHERE $UNSORTED ORDER BY q.subject IS NOT NULL, q.id") { it.long(0) }
        if (ids.isEmpty()) return
        val model = ai.model(Role.FIRST) ?: return
        var done = 0
        for (part in ids.chunked(SORT)) {
            progress = progress.copy(stage = "Sorting by subject", done = done, total = ids.size)
            val list = part.mapNotNull(store::question)
            val filed = try { Answers.parseFiles(ai.ask(model, "sort", Answers.filePrompt(list.mapIndexed { i, q -> ToSolve(i + 1, q.text, q.options) }))) } catch (e: AiTrouble) {
                if (e.kind == Trouble.STOPPED || e.kind == Trouble.BUDGET) throw e
                warnings += "Some questions could not be sorted by subject: " + e.message
                return
            }
            db.together { list.forEachIndexed { i, q ->
                filed[i + 1]?.let { f -> file(q, listOf(f)) }
                // Asked once and not judged: counted as lasting, so it is not asked about for ever.
                db.run("UPDATE question SET changes = 0 WHERE id = ? AND changes IS NULL", q.id)
            } }
            done += part.size
        }
    }

    /** Files clear cases by their words alone, without any AI. Returns how many. */
    fun sortByWords(): Int = db.together {
        store.questions("WHERE q.subject IS NULL AND q.review <> 2").count { q -> Subjects.language(q.text, q.options)?.let { db.run("UPDATE question SET subject = ? WHERE id = ?", it, q.id) } != null }
    }

    // ---- one question again ----

    /** The AIs solve a question once more and are not told the stored answer. If most of them do not agree with it, it goes back to the review desk and rests until the person decides. */
    fun verify(id: Long): Verdict {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        if (q.kind != "mcq") throw Refused("Only questions with options can be checked.")
        val old = db.query("SELECT role, model, option, reason, subject, topic, changes FROM vote WHERE question_id = ?", id) { r -> List(7) { i -> if (r.isNull(i)) null else if (i == 2 || i == 6) r.long(i) else r.text(i) } }
        db.run("DELETE FROM vote WHERE question_id = ?", id)
        var last: AiTrouble? = null
        fun ask(role: Role) { ai.model(role)?.let { m -> try { vote(role, m, listOf(q), true) } catch (e: AiTrouble) { last = e } } }
        ask(Role.FIRST); ask(Role.SECOND)
        if (votes(q).values.map { it.option }.let { v -> v.any { it != q.answer } }) ask(Role.JUDGE)
        val said = votes(q)
        if (said.isEmpty()) {
            db.together { old.forEach { db.run("INSERT OR REPLACE INTO vote(question_id, role, model, option, reason, subject, topic, changes) VALUES(?,?,?,?,?,?,?,?)", id, *it.toTypedArray()) } }
            throw last ?: AiTrouble(Trouble.NO_KEY, "Add an AI key in Settings first.")
        }
        val with = said.values.count { it.option == q.answer }
        val same = with * 2 > said.size
        val day = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH).withZone(java.time.ZoneId.systemDefault()).format(store.now())
        if (same) db.run("UPDATE question SET note = ? WHERE id = ?", "Checked again on $day. $with of ${said.size} AIs give the same answer.", id)
        else db.run("UPDATE question SET review = 0, checked = 1, status = 'NEEDS_REVIEW', note = ? WHERE id = ?", "You asked for a check on $day, and the AIs do not confirm the answer in your bank.", id)
        val names = db.query("SELECT role, model FROM vote WHERE question_id = ?", id) { Role.valueOf(it.text(0)!!) to it.text(1)!! }.toMap()
        return Verdict(same, q.answer, said.entries.sortedBy { it.key }.map { (r, s) -> Triple(names[r].orEmpty(), s.option, s.reason) })
    }

    private fun heading(h: ExamHeading) = buildJsonObject { put("name", h.name); put("post", h.post); put("year", h.year) }
    private fun heading(s: String): ExamHeading? = Reading.jsonIn(s)?.let { Reading.heading(it) }
}
