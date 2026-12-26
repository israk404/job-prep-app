package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*

/** [resting]: nothing can be done right now, for example without internet, so the phone may sleep. */
data class Progress(
    val running: Boolean = false, val stage: String = "", val done: Int = 0, val total: Int = 0, val message: String? = null,
    val added: Int = 0, val known: Int = 0, val trouble: Trouble? = null, val resting: Boolean = false
)

/** What the AIs say about one question when they are asked again. [same]: most of them give the stored answer. */
class Verdict(val same: Boolean, val stored: Int?, val votes: List<Triple<String, Int?, String>>)

/**
 * Reads the chosen pages, stores what they hold and lets every answer be checked. Safe to stop and continue at any point.
 * It works side by side with [prep], which gets the pages ready, and ends when nothing is left for either of them.
 */
class Job(private val store: Store, private val ai: Ai, private val files: Files, private val patience: Patience = Patience()) {
    /** How long to wait before the next try, in milliseconds. The last one is repeated until [most] tries were made. */
    class Patience(val network: List<Long> = listOf(20, 40, 60, 120, 300, 600).map { it * 1000L }, val busy: List<Long> = listOf(60, 120, 300, 600).map { it * 1000L }, val most: Int = 150, val phone: Long = 10 * 60_000L)

    private val db = store.db
    lateinit var prep: Prep
    @Volatile var progress = Progress(); private set
    private var worker: Thread? = null
    private val warnings = LinkedHashSet<String>()

    companion object {
        const val BATCH = 20
        /** So many unchecked questions are not left lying until all pages are read: the person can begin with the review. */
        private const val EARLY = 40
        private const val TEXT_PER_REQUEST = 5000
        private const val LIVE = "q.kind = 'mcq' AND q.checked = 0 AND q.review <> 2 AND q.status <> 'INCOMPLETE'"
        /** Stands in "reread" while the person waits for a better version of a note, a word or a written answer. */
        const val BETTER = 2
        /** Notes, words and written questions that an AI made and nobody has checked. */
        private const val CARDS = "q.kind <> 'mcq' AND q.checked = 0 AND q.review <> 2 AND q.reread <> $BETTER"
        /** Written questions without an answer, or only with the one the source prints. What the AI has left out once is not asked for again. */
        private const val UNANSWERED = "q.kind = 'written' AND q.review = 0 AND q.status <> 'INCOMPLETE' AND (q.reread = $BETTER OR q.checked = 1 AND COALESCE(q.note, '') IN ('', '${Store.DIFFER}') AND (q.explanation IS NULL AND q.options = '[]' OR q.source = 'printed'))"
        private const val TO_IMPROVE = "q.kind IN ('note', 'word') AND q.reread = $BETTER AND q.review <> 2"
        private const val CROPS = 4
        private const val SORT = 40
        /** Settled questions that nobody has filed, or whose answer nobody has judged as lasting. */
        private const val UNSORTED = "q.review <> 2 AND q.status <> 'INCOMPLETE' AND q.checked = 1 AND (q.subject IS NULL OR q.changes IS NULL)"
        const val OFFLINE = "Waiting for the internet"
        const val BUSY = "The AI is busy. It is asked again soon"
        const val PREPARING = "Getting pages ready"
    }

    fun waitingPages() = db.count("SELECT COUNT(*) FROM page WHERE state = 'queue'")
    private fun waitingAnswers() = db.count("SELECT COUNT(*) FROM question q WHERE $LIVE")
    fun waitingChecks() = waitingAnswers() + db.count("SELECT COUNT(*) FROM question q WHERE ($CARDS) OR ($UNANSWERED) OR ($TO_IMPROVE)")
    fun waitingLooks() = db.count("SELECT COUNT(*) FROM question WHERE reread = 1")
    fun withoutSubject() = db.count("SELECT COUNT(*) FROM question q WHERE $UNSORTED AND q.subject IS NULL")

    // ---- running, pausing, waiting ----

    private val bell = Object()
    /** Set while the work runs and the person adds more, so nothing stays behind. */
    private var more = false
    private var alive = false

    /**
     * Starts the work, or lets the running work know that there is more. [begin] and [done] are called around it, for example to tell Android.
     * Whoever starts again while [done] still runs gets a new round after it, so the two never overlap.
     */
    @Synchronized fun start(begin: () -> Unit = {}, done: () -> Unit = {}) {
        ai.stop = false
        val fresh = Progress(running = true, stage = "Starting")
        if (alive) { more = true; if (!progress.running) progress = fresh; ring(); return }
        alive = true; more = false; progress = fresh
        worker = Thread {
            do {
                synchronized(this) { warnings.clear(); blank.clear(); read = 0; since = System.currentTimeMillis() }
                begin()
                do {
                    var kind: Trouble? = null
                    val end = try { patiently(); null } catch (e: AiTrouble) { kind = e.kind; explain(e) } catch (e: Exception) { "Something went wrong: ${e.message ?: e.javaClass.simpleName}" }
                } while (goOn(end, kind))
                done()
            } while (again())
        }.also { it.name = "import"; it.start() }
    }

    /** True when more came in during the round. */
    @Synchronized private fun goOn(end: String?, kind: Trouble?): Boolean {
        if (more) { more = false; return true }
        progress = progress.copy(running = false, resting = false, trouble = kind, stage = if (end == null) "Finished" else if (kind == Trouble.STOPPED) "Paused" else "Stopped", message = (listOfNotNull(end) + warnings + listOfNotNull(blank.ifEmpty { null }?.let { b -> "Nothing was found on: " + b.take(3).joinToString("; ") + if (b.size > 3) " and ${b.size - 3} more." else "." })).joinToString("\n").ifEmpty { null })
        return false
    }

    @Synchronized private fun again(): Boolean { if (more) { more = false; return true }; alive = false; return false }

    fun pause() { ai.stop = true; ring() }
    val paused get() = ai.stop
    fun join() { worker?.join() }

    /** Something has changed: a page is ready, the internet is back, or the person pressed Pause. */
    fun ring() = synchronized(bell) { bell.notifyAll() }

    /** Waits for [ms], or until something changes. The phone may sleep meanwhile. */
    private fun rest(ms: Long, why: String) {
        progress = progress.copy(stage = why, resting = true)
        synchronized(bell) { if (!ai.stop) bell.wait(ms) }
        progress = progress.copy(resting = false)
        since = System.currentTimeMillis()
        if (ai.stop) throw AiTrouble(Trouble.STOPPED, "Paused.")
    }

    @Volatile private var steps = 0
    /** When the internet is gone or a service is overloaded, the work waits and goes on by itself. */
    private fun patiently() {
        var tries = 0
        while (true) {
            val before = steps
            try { return work() } catch (e: AiTrouble) {
                val waits = when (e.kind) { Trouble.NETWORK -> patience.network; Trouble.BUSY -> patience.busy; else -> emptyList() }
                if (steps > before) tries = 0
                if (waits.isEmpty() || tries >= (if (e.kind == Trouble.NETWORK) patience.most else waits.size)) throw e
                rest(waits[minOf(tries++, waits.size - 1)], if (e.kind == Trouble.NETWORK) OFFLINE else BUSY)
            }
        }
    }

    private fun explain(e: AiTrouble): String = when (e.kind) {
        Trouble.STOPPED -> "Everything done so far is saved. Continue whenever you like."
        Trouble.DAILY_LIMIT -> e.message + " It starts again at " + java.time.format.DateTimeFormatter.ofPattern("h:mm a").withZone(java.time.ZoneId.systemDefault()).format(Budget.nextFreeReset(store.now())) + ". Everything done so far is saved."
        Trouble.NO_KEY -> "Add an AI key in Settings first."
        Trouble.PHONE -> e.message!!
        else -> e.message + " Everything done so far is saved."
    }

    private fun work() {
        while (true) {
            readPages()
            if (prep.left == 0 && waitingPages() == 0) break
            if (waitingAnswers() >= EARLY) check()
            if (waitingPages() == 0) awaitPhone()
        }
        nameExams()
        lookAgain()
        check()
        improve()
        answerWritten()
        checkCards()
        sort()
        sortTopics()
    }

    /** Nothing to read yet: the phone is still getting the pages ready. */
    private fun awaitPhone() {
        if (prep.silence() > patience.phone && System.currentTimeMillis() - since > patience.phone) throw AiTrouble(Trouble.PHONE, "The phone did not get the pages ready. Open the app and leave it open for a moment, then tap Continue.")
        progress = progress.copy(stage = PREPARING, done = read, total = read + prep.left)
        synchronized(bell) { if (!ai.stop && waitingPages() == 0 && prep.left > 0) bell.wait(1000) }
        if (ai.stop) throw AiTrouble(Trouble.STOPPED, "Paused.")
    }
    private var since = 0L
    /** Pages finished in this run. */
    private var read = 0

    // ---- reading ----

    private fun readPages() {
        while (true) {
            if (ai.stop) throw AiTrouble(Trouble.STOPPED, "Paused.")
            val page = store.pages("state = 'queue' ORDER BY id LIMIT 1").firstOrNull() ?: break
            progress = progress.copy(stage = "Reading pages", done = read, total = read + waitingPages() + prep.left)
            val batch = store.batch(page.batch)
            val together = if (page.mode == "text") textRun(page) else listOf(page)
            try { readTogether(batch, together) } catch (e: AiTrouble) {
                if (e.kind != Trouble.OTHER) throw e
                fail(together, e.message!!)
            }
            read += together.size; steps++; since = System.currentTimeMillis()
            if (waitingAnswers() >= EARLY) check()
        }
    }

    private fun fail(pages: List<Page>, why: String) = pages.forEach { db.run("UPDATE page SET state = 'fail', problem = ? WHERE id = ?", why, it.id) }

    /** Neighbouring PDF pages with exact text are read in one request. */
    private fun textRun(first: Page): List<Page> {
        val next = store.pages("state = 'queue' AND mode = 'text' AND file_id = ? AND batch_id = ? AND id >= ? AND limits = ${if (first.limits) 1 else 0} ORDER BY id LIMIT 4", first.file, first.batch, first.id)
        var size = 0
        return next.takeWhile { size += it.text.length; size <= TEXT_PER_REQUEST || it.id == first.id }
    }

    /** Notes, new questions and written answers need more understanding than copying, so the best AI writes them. When it cannot, the next one does. */
    private fun makers(pictures: Boolean = false): List<Model> = ai.makers().filter { !pictures || ai.data.sees(it) }
    /** Which AI wrote what in this run, so that another one looks at it. */
    private val writers = java.util.concurrent.ConcurrentHashMap<Long, String>()

    /** Asks the first of [models] that answers. One that has no more free requests today or is gone is passed over. */
    private fun ask(models: List<Model>, purpose: String, prompt: String, images: List<ByteArray> = emptyList(), fine: Boolean = true, care: Int = 0): Pair<Model, String> {
        for ((i, m) in models.withIndex()) try { return m to ai.ask(m, purpose, prompt, images, fine, care = care) } catch (e: AiTrouble) {
            if (i == models.size - 1 || e.kind !in setOf(Trouble.DAILY_LIMIT, Trouble.NO_MODEL, Trouble.BUSY, Trouble.BAD_KEY, Trouble.NO_CREDIT)) throw e
        }
        throw AiTrouble(Trouble.NO_KEY, "")
    }

    private fun readTogether(batch: Batch, pages: List<Page>) {
        val first = pages.first()
        val images = pages.flatMap { p -> (0 until p.images).mapNotNull { files.read(picture(p.id, it)) } }
        if (!first.exact && images.isEmpty()) return fail(pages, "The picture of this page is missing.")
        val limits = batch.limits(first.limits); val none = batch.way == Batch.NONE
        // Printed questions are copied by the AI that reads. Everything that has to be made comes from another request to a better one.
        val copy = if (none && !(first.mode == "typed" && Reading.hasOptions(first.text))) emptySet() else batch.makes.filter { it in Kind.QUESTIONS }.toSet(); var make = batch.makes - copy
        val texts = pages.map { it.text }; val next = after(pages.last())
        var reader: Model? = null; var maker: Model? = null
        fun fetch(models: List<Model>, purpose: String, prompt: String, care: Int = 0): ReadPage? {
            if (models.isEmpty()) throw AiTrouble(Trouble.NO_KEY, "")
            for (attempt in 1..2) { val (m, reply) = ask(models, purpose, prompt, images, !first.exact, care); if (reader == null) reader = m; if (care > 0) maker = m; Reading.parse(reply)?.let { return it } }
            return null
        }
        val copied = if (copy.isEmpty()) ReadPage(null, emptyList()) else fetch(listOfNotNull(ai.model(Role.READ)), "read", when (first.mode) { "image" -> Reading.imagePrompt(copy, limits); "typed" -> Reading.typedPrompt(texts, next, copy, limits); else -> Reading.textPrompt(texts, next, copy, limits) })
            ?: return fail(pages, "The AI's reply for this page could not be understood.")
        // It only looked like questions, so some are made after all.
        if (none && copied.questions.isEmpty() && copied.left.isEmpty()) make = batch.makes
        val home = belongs(first)
        val new = if (make.isEmpty()) ReadPage(null, emptyList()) else fetch(makers(images.isNotEmpty()), "make", Making.prompt(first.mode, texts, next, make, limits, none, home?.takeIf { it.many && it.topic != null }?.let { Making.About(it.topic!!, it.rules) }), care = 1) ?: return fail(pages, "The AI's reply for this page could not be understood.")
        val result = ReadPage(copied.heading, copied.questions + new.questions.filter { (if (it.written) Kind.WRITTEN else Kind.MCQ) in make }, new.notes, new.words, copied.left)
        // Whatever the AI did, only the numbers the person asked for are taken.
        val (over, mine) = result.questions.filter { Kind.WRITTEN in batch.makes || !it.written }.filter { Kind.MCQ in batch.makes || it.written }.partition { !it.made && limits.outside(it.number) }
        val offline = if (pages.all { it.whole }) pages.map { it.text } else emptyList()
        val (made, printed) = mine.partition { it.made }
        val looked = secondLook(printed, images, offline, reader!!, exact = first.exact) + made.map { Triple(it, null, null) }
        val grams = pages.map { BanglaText.grams(it.text, 4) }
        val left = result.left + listOfNotNull(over.mapNotNull { it.number }.ifEmpty { null }?.let { LeftOut(spans(it), "outside ${limits.range}") })
        db.together {
            // What was left out before may belong to another exam, so its name is looked for.
            val exam = batch.exam?.takeIf { batch.way == Batch.ONE && first.limits }?.let(store::examNamed)
            var added = 0; var known = 0
            fun note(a: Store.Added) { when (a) { is Store.Added.New -> added++; is Store.Added.Known -> known++ }; maker?.let { writers[a.id] = it.base } }
            for ((q, doubt, unsure) in looked) {
                if (q.question.isBlank() && q.options.all { it.isBlank() }) continue
                val on = if (pages.size == 1) first else BanglaText.grams(q.question + q.options.joinToString(" "), 4).let { g -> pages[grams.indices.maxByOrNull { i -> g.count { x -> x in grams[i] } }!!] }
                note(store.add(q, on, doubt, unsure, exam))
            }
            // The questions something was made from have been filed by the person already.
            fun settleIn(a: Store.Added) { if (a is Store.Added.New && home?.subject != null) db.run("UPDATE question SET subject = ?, topic = ?, mine = 1 WHERE id = ?", home.subject, home.topic, a.id) }
            if (Kind.NOTE in batch.makes) result.notes.forEach { n -> store.add(n, first).let { a -> note(a); settleIn(a) } }
            if (Kind.WORD in batch.makes) result.words.forEach { w -> store.add(w, first).let { a -> note(a); settleIn(a) } }
            pages.forEach { store.locate(it.id) }
            val h = result.heading?.let { heading(it).toString() }
            // Pages that were read together also come back together. An empty list marks the others as not taken as a whole.
            val out = left.ifEmpty { null }?.let { l -> buildJsonArray { l.forEach { x -> addJsonObject { put("n", x.what); put("why", x.why); if (pages.size > 1) putJsonArray("with") { pages.forEach { add(it.id) } } } } }.toString() }
            pages.forEachIndexed { i, p -> db.run("UPDATE page SET state = 'done', problem = NULL, heading = CASE WHEN mode = 'typed' THEN COALESCE(?, heading) ELSE ? END, omitted = ? WHERE id = ?", if (i == 0) h else null, if (i == 0) h else null, if (i == 0) out else out?.let { "[]" }, p.id) }
            progress = progress.copy(added = progress.added + added, known = progress.known + known)
        }
        if (result.empty && left.isEmpty()) pages.forEach { p -> blank += db.one("SELECT name, kind FROM file WHERE id = ?", p.file) { f -> if (p.mode == "typed") "“${f.text(0)}”" else f.text(0)!!.removeSuffix(".pdf") + if (f.text(1) == "pdf") ", page ${p.no}" else "" }.orEmpty() }
    }
    /** What a typed page remembers when it was made from questions of the bank. [many]: from a whole topic, not from one question. */
    private class Home(val subject: String?, val topic: String?, val many: Boolean) { val rules get() = many && subject == "math" }
    private fun belongs(p: Page): Home? = if (p.mode != "typed") null else db.one("SELECT heading FROM page WHERE id = ?", p.id) { it.text(0) }?.let(Reading::jsonIn)?.let { o -> (o["from"] as? JsonArray)?.let { Home(o["subject"].text(), o["topic"].text(), it.size > 1) } }

    /** Pages that gave nothing in this run. */
    private val blank = mutableListOf<String>()

    /** 1, 2, 3, 7 becomes "1-3, 7". */
    private fun spans(numbers: List<Int>): String {
        val out = mutableListOf<IntArray>()
        for (n in numbers.distinct().sorted()) out.lastOrNull()?.takeIf { it[1] == n - 1 }?.let { it[1] = n } ?: out.add(intArrayOf(n, n))
        return out.joinToString(", ") { (a, b) -> if (a == b) "$a" else "$a-$b" }
    }

    /** How the next page begins, so a question that runs over the page break can be finished. */
    private fun after(last: Page): String? = (last.next ?: store.pages("file_id = ? AND mode = 'text' AND no = ? ORDER BY id DESC LIMIT 1", last.file, last.no + 1).firstOrNull()?.text)?.take(500)

    /** Returns each question with the words nobody else could confirm, and the other reading when two readings still differ. */
    private fun secondLook(read: List<ReadQuestion>, images: List<ByteArray>, offline: List<String>, reader: Model, exact: Boolean): List<Triple<ReadQuestion, String?, String?>> {
        fun words(q: ReadQuestion) = if (offline.isEmpty()) Misread.NOT_COMPARED else Misread.unseenWords(q.question, q.options, offline).ifEmpty { null }?.packed()
        val usual = Misread.usual(read.map { it.options })
        fun lacking(q: ReadQuestion) = !q.written && Misread.lacksOptions(q.options, usual)
        val flagged = read.withIndex().filter { (_, q) -> q.question.isNotBlank() && (offline.isEmpty() || lacking(q) || if (exact) Misread.unseenWords(q.question, q.options, offline).isNotEmpty() else Misread.needsSecondLook(q.question, q.options, offline)) }
        fun look(eyes: Model, at: List<IndexedValue<ReadQuestion>>): Map<Int, ReadQuestion> = if (at.isEmpty() || images.isEmpty()) emptyMap() else try {
            // The number of the reply is only the place in this list, so the printed one has to be taken off here.
            Reading.parse(ai.ask(eyes, "look again", Reading.againPrompt(at.map { it.index + 1 to it.value }, ::lacking), images))?.questions.orEmpty().mapNotNull { q -> q.number?.let { it - 1 to q.copy(question = Reading.bare(q.question, read.getOrNull(it - 1)?.number, q.options.isNotEmpty())) } }.toMap()
        } catch (e: AiTrouble) {
            if (e.kind == Trouble.STOPPED) throw e
            warnings += "Second reading skipped for some questions: " + e.message
            emptyMap()
        }
        val seen = ai.model(Role.LOOK)?.takeIf { it != reader }?.let { look(it, flagged) }.orEmpty()
        // Without another AI the same one is at least asked for the options it has left out.
        val again = seen + look(reader, flagged.filter { (i, q) -> lacking(q) && i !in seen })
        return read.mapIndexed { i, q ->
            val b = again[i]
            when {
                exact && !lacking(q) && Misread.unseenWords(q.question, q.options, offline).isEmpty() -> Triple(q, null, null)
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
            done += batch.size; steps++
        }
    }

    private fun compare(q: Question, read: ReadQuestion) {
        val seen = read.copy(question = Reading.bare(read.question, db.one("SELECT number FROM seen WHERE question_id = ? AND number IS NOT NULL ORDER BY page_id = ? DESC LIMIT 1", q.id, q.pageId ?: 0L) { it.int(0) }, read.options.isNotEmpty()))
        if (q.status == Status.INCOMPLETE && q.kind == Kind.MCQ && Answers.isComplete(seen.question, seen.options)) {
            db.run("UPDATE question SET text = ?, options = ?, status = ?, note = NULL, doubt = NULL, checked = 0 WHERE id = ?", seen.question, seen.options.packed(), Status.NEEDS_REVIEW.name, q.id)
            if (seen.explanation != null && q.explanation == null) db.run("UPDATE question SET explanation = ?, source = 'printed' WHERE id = ?", seen.explanation, q.id)
            store.finder.put(Stored(q.id, seen.question, seen.options, false))
            return
        }
        val same = Misread.agree(q.text, q.options, seen.question, seen.options)
        val note = if (same) "Read again from the picture: the same text." else "Read again from the picture: the text differs."
        db.run("UPDATE question SET doubt = ?, note = ? WHERE id = ?", if (same) null else buildJsonObject { put("q", seen.question); put("o", seen.options.packed()) }.toString(), note, q.id)
        if (q.kind == Kind.MCQ && seen.explanation != null && (q.explanation == null || q.source == "ai")) db.run("UPDATE question SET explanation = ?, source = 'printed', checked = 0 WHERE id = ?", seen.explanation, q.id)
    }

    // ---- exams ----

    private class OnPage(val question: Long, val number: Int?, val exam: Long?)

    /**
     * Finds out which exam each question belongs to. The parts of one PDF may be read on different days, so all its finished pages
     * are looked at together, and the later part takes over the exam of the earlier one.
     */
    private fun nameExams() {
        for (batch in db.query("SELECT id FROM batch b WHERE grouped = 0 AND NOT EXISTS (SELECT 1 FROM page p WHERE p.batch_id = b.id AND p.state IN ('queue', 'new')) AND NOT EXISTS (SELECT 1 FROM todo t WHERE t.batch_id = b.id AND t.problem IS NULL)") { it.long(0) }) {
            // Where the person named the exam, or said there is none, nothing has to be found out.
            if (store.batch(batch).way.let { it == Batch.NONE || it == Batch.ONE && db.count("SELECT COUNT(*) FROM page WHERE batch_id = $batch AND limits = 0") == 0 }) { db.run("UPDATE batch SET grouped = 1 WHERE id = ?", batch); continue }
            val mine = store.pages("batch_id = ? AND state = 'done' ORDER BY id", batch)
            val pdfs = mine.map { it.file }.distinct().filter { f -> db.one("SELECT kind FROM file WHERE id = ?", f) { it.text(0) } == "pdf" }.toSet()
            val pages = mine.map { it.file }.distinct().flatMap { f ->
                // A page that was read twice counts once, with its newest reading.
                if (f in pdfs) store.pages("file_id = ? AND state = 'done' AND batch_id NOT IN (SELECT id FROM batch WHERE way = 'none') ORDER BY no, part, id", f).associateBy { it.no to it.part }.values else mine.filter { it.file == f }
            }
            val onPage = pages.map { p -> db.query("SELECT s.question_id, s.number, s.exam_id FROM seen s JOIN question q ON q.id = s.question_id WHERE s.page_id = ? AND q.kind IN ('mcq', 'written') ORDER BY s.rowid", p.id) { OnPage(it.long(0), it.intOrNull(1), if (it.isNull(2)) null else it.long(2)) } }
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
        val total = waitingAnswers()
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
            if (judge != null) optional { closer(judge, split) }
            // Nobody else could be asked: the same AI looks again, this time slowly and at both answers.
            else optional { closer(first, split.filter { q -> q.printed is PrintedKey.Option && Role.SECOND !in votes(q) }) }
            settle(batch, first)
            steps++; progress = progress.copy(stage = "Checking answers", done = (total - waitingAnswers()).coerceAtLeast(0), total = total)
        }
    }

    private fun optional(block: () -> Unit) = try { block() } catch (e: AiTrouble) {
        if (e.kind == Trouble.STOPPED || e.kind == Trouble.BUDGET || e.kind == Trouble.NETWORK) throw e
        warnings += "Some answers were checked by one AI only: " + e.message
        Unit
    }

    private fun votes(q: Question): Map<Role, Solved> = db.query("SELECT role, option, reason, subject, topic, changes FROM vote WHERE question_id = ?", q.id) { Role.valueOf(it.text(0)!!) to Solved(it.intOrNull(1), it.text(2).orEmpty(), it.text(3), it.text(4), it.intOrNull(5)?.let { c -> c == 1 }) }.toMap()

    /** Lets an AI decide between the answers a question got so far. */
    private fun closer(model: Model, questions: List<Question>, single: Boolean = false) {
        fun given(q: Question): List<Int?> = ((if (q.answer != null || q.printed == PrintedKey.NoCorrectOption) listOf(q.answer) else emptyList()) + votes(q).values.map { it.option }).distinct()
        val (split, other) = questions.filter { Role.JUDGE !in votes(it) }.partition { !it.picture && given(it).size > 1 }
        if (split.isNotEmpty()) {
            val items = split.mapIndexed { i, q -> ToSolve(i + 1, q.text, q.options) to given(q) }
            save(Role.JUDGE, model, split, Answers.parseSolved(ai.ask(model, "solve", Answers.closerPrompt(items), single = single, care = 2), items.map { it.first }))
        }
        if (other.isNotEmpty()) vote(Role.JUDGE, model, other, single)
    }

    private fun vote(role: Role, model: Model, questions: List<Question>, single: Boolean = false) {
        val open = questions.filter { role !in votes(it) }
        val (drawn, plain) = open.partition { it.picture }
        if (plain.isNotEmpty()) {
            val items = plain.mapIndexed { i, q -> ToSolve(i + 1, q.text, q.options) }
            var solved = Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(items), single = single, care = 1), items)
            if (solved.size < items.size) {
                val rest = items.filter { it.id !in solved }
                solved = solved + Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(rest), single = single, care = 1), rest)
            }
            if (solved.isEmpty()) throw AiTrouble(Trouble.OTHER, "${model.name} sent answers that could not be understood.")
            save(role, model, plain, solved)
        }
        for (q in drawn) {
            val images = q.pageId?.let { p -> store.pages("id = ?", p).firstOrNull()?.let { page -> (0 until page.images).mapNotNull { files.read(picture(p, it)) } } }.orEmpty()
            val items = listOf(ToSolve(1, q.text, q.options))
            save(role, model, listOf(q), Answers.parseSolved(ai.ask(model, "solve", Answers.solvePrompt(items) + "The question needs a drawing or chart. Find it on the page in the images.\n", images, single = single, care = 1), items))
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
        val decided = batch.map { q -> val v = votes(q); Triple(q, v, Answers.decide(q.printed.let { if (it is PrintedKey.Option && it.index >= q.options.size) PrintedKey.Missing else it }, v[Role.FIRST], v[Role.SECOND], v[Role.JUDGE], q.made)) }
        val toCheck = decided.filter { (q, _, d) -> q.explanation != null && q.source == "printed" && d.answer != null && d.status != Status.NEEDS_REVIEW }
        val items = toCheck.mapIndexed { i, (q, _, d) -> Triple(ToSolve(i + 1, q.text, q.options), d.answer!!, q.explanation!!) }
        val checks = if (items.isEmpty()) emptyMap() else Answers.parseExplanations(ai.ask(checker, "explanations", Answers.explanationPrompt(items), care = 1))
        val byQuestion = toCheck.mapIndexed { i, t -> t.first.id to checks[i + 1] }.toMap()
        db.together {
            for ((q, v, d) in decided) {
                var text = q.explanation; var source = q.source; var old = q.old
                val c = byQuestion[q.id]
                if (c != null && !c.ok && c.better != null) { old = q.explanation; text = c.better; source = "fixed" }
                if (text == null && d.answer != null) v.values.firstOrNull { it.option == d.answer && it.reason.isNotBlank() }?.let { text = it.reason; source = "ai" }
                val note = listOfNotNull(d.note, c?.problem?.let { "Printed explanation corrected: $it" }?.takeIf { source == "fixed" }).joinToString(" ")
                db.run("UPDATE question SET answer = ?, status = ?, note = ?, explanation = ?, source = ?, old_explanation = ?, checked = 1 WHERE id = ?", d.answer, d.status.name, note, text, source, old, q.id)
                // The better AI files better.
                file(q, listOf(Role.SECOND, Role.JUDGE, Role.FIRST).mapNotNull { v[it] }.map { Filed(it.subject, it.topic, it.changes) })
            }
        }
    }

    // ---- notes, words and written questions ----

    /** A paper prints only the questions, so an AI writes the model answers, and builds on what the source prints. Another one looks at them in [checkCards]. */
    private fun answerWritten() {
        val total = db.count("SELECT COUNT(*) FROM question q WHERE $UNANSWERED")
        var done = 0; var silent = 0
        while (true) {
            val batch = Written.together(store.questions("WHERE $UNANSWERED ORDER BY q.page_id, q.id LIMIT 8"))
            if (batch.isEmpty()) break
            progress = progress.copy(stage = "Writing answers", done = done, total = total)
            val again = db.query("SELECT id FROM question q WHERE $UNANSWERED AND q.reread = $BETTER") { it.long(0) }.toSet()
            val (writer, reply) = ask(makers(), "write answers", Written.prompt(batch, again), care = 1)
            val got = Written.parse(reply)
            // One empty reply may be an accident.
            if (got.isEmpty() && silent++ == 0) continue
            db.together { batch.forEachIndexed { i, q ->
                val a = got[i + 1]
                if (a == null) db.run("UPDATE question SET note = ?, checked = 1, reread = 0 WHERE id = ?", "The AI wrote no answer for this question.", q.id)
                else {
                    writers[q.id] = writer.base
                    db.run("UPDATE question SET options = ?, explanation = ?, source = 'ai', old_explanation = COALESCE(?, old_explanation), tip = ?, note = ?, checked = 0, reread = 0 WHERE id = ?", a.points.packed(), a.text, Written.printed(q), a.tip, a.wrong, q.id)
                }
            } }
            done += batch.size; steps++; silent = 0
        }
    }

    /** Writes the notes and words again that the person wants to have better, each from what it says now. */
    private fun improve() {
        val all = store.questions("WHERE $TO_IMPROVE ORDER BY q.id")
        for ((done, q) in all.withIndex()) {
            progress = progress.copy(stage = "Writing it better", done = done, total = all.size)
            val now = (listOf(q.text) + if (q.kind == Kind.NOTE) q.options.map(Notes::plain) else listOf("Meaning", "Same meaning", "Opposite", "Example").zip(q.options).filter { it.second.isNotEmpty() }.map { (n, v) -> "$n: $v" }).joinToString("\n")
            val prompt = Making.prompt("typed", listOf(now), null, setOf(q.kind), Limits(), false, better = true)
            // One empty reply may be an accident.
            for (attempt in 1..2) {
                val (writer, reply) = ask(makers(), "make", prompt, care = 1); val r = Reading.parse(reply)
                val n = r?.notes?.firstOrNull()?.takeIf { q.kind == Kind.NOTE }; val w = r?.words?.firstOrNull()?.takeIf { q.kind == Kind.WORD }
                if (n != null) db.run("UPDATE question SET options = ?, tip = ?, note = ?, checked = 0 WHERE id = ?", r.notes.flatMap { it.lines }.sortedBy(Notes::added).packed(), n.tip, n.doubt, q.id)
                if (w != null) db.run("UPDATE question SET options = ?, tip = ?, note = NULL, checked = 0 WHERE id = ?", listOf(w.meaning, w.same.orEmpty(), w.opposite.orEmpty(), w.example.orEmpty()).packed(), w.tip, q.id)
                if (n != null || w != null) { writers[q.id] = writer.base; break }
            }
            db.run("UPDATE question SET reread = 0 WHERE id = ?", q.id); steps++
        }
    }

    /** Another AI looks at what an AI has made. Where it finds nothing wrong, the person may approve many at once. */
    private fun checkCards() {
        val total = db.count("SELECT COUNT(*) FROM question q WHERE $CARDS")
        if (total == 0) return
        val best = makers().firstOrNull()?.base; val all = listOfNotNull(ai.model(Role.SECOND), ai.model(Role.FIRST), ai.model(Role.JUDGE)).distinct()
        var done = 0
        while (true) {
            // What different AIs wrote is not looked at together, because nobody checks their own work.
            val waiting = store.questions("WHERE $CARDS ORDER BY q.page_id, q.id LIMIT $BATCH"); val writer = waiting.firstOrNull()?.let { writers[it.id] } ?: best
            val batch = waiting.takeWhile { (writers[it.id] ?: best) == writer }
            if (batch.isEmpty()) break
            val models = all.filter { it.base != writer }.ifEmpty { all }
            progress = progress.copy(stage = if (batch.all { it.kind == Kind.WRITTEN }) "Checking written answers" else "Checking notes and words", done = done, total = total)
            // The person's own text goes along, so the cards can be compared with it.
            val from = batch.filter { it.kind != Kind.WORD }.mapNotNull { it.pageId }.distinct().mapNotNull { p -> store.pages("id = ? AND mode <> 'image'", p).firstOrNull() }.filter { belongs(it)?.rules != true }
            val items = batch.mapIndexed { i, q -> Making.Item(i + 1, q.kind, q.text, q.options, q.explanation, from.indexOfFirst { it.id == q.pageId && q.kind != Kind.WORD }.takeIf { it >= 0 }, q.tip) }
            var checks = emptyMap<Int, Making.Check>()
            optional { checks = Making.parseChecks(ask(models, "check cards", Making.checkPrompt(items, from.map { it.text.take(5000) }), care = 1).second) }
            db.together {
                batch.forEachIndexed { i, q ->
                    val c = checks[i + 1]
                    val (stay, go) = if (c == null || q.kind != Kind.NOTE) q.options to emptyList() else Making.without(q.options, c.drop)
                    // Nothing would be left of a note that the AI wrote alone, so the person looks at it.
                    val empty = stay.isEmpty() && go.isNotEmpty()
                    if (go.isNotEmpty() && !empty) db.run("UPDATE question SET options = ? WHERE id = ?", stay.packed(), q.id)
                    if (c != null && 0 in c.drop) db.run("UPDATE question SET tip = NULL WHERE id = ?", q.id)
                    val note = listOfNotNull(q.note?.let { "The AI that wrote this doubts the source: $it" }, c?.problem, "No second AI has looked at this.".takeIf { c == null }, "The second AI could not confirm this. Compare it with another source.".takeIf { empty && c?.problem == null }).joinToString(" ").ifEmpty { "A second AI found nothing wrong." }
                    val clear = c != null && c.ok && q.note == null && !empty
                    db.run("UPDATE question SET status = ?, note = ?, checked = 1 WHERE id = ?", (if (clear) Status.VERIFIED else Status.NEEDS_REVIEW).name, note, q.id)
                    if (c != null) file(q, listOf(c.filed))
                }
            }
            done += batch.size; steps++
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
            steps++
            db.together { list.forEachIndexed { i, q ->
                filed[i + 1]?.let { f -> file(q, listOf(f)) }
                // Asked once and not judged: counted as lasting, so it is not asked about for ever.
                db.run("UPDATE question SET changes = 0 WHERE id = ? AND changes IS NULL", q.id)
            } }
            done += part.size
        }
    }

    /** Finds a topic for approved questions that have none. The person asks for it, one subject at a time. */
    private fun sortTopics() {
        val subject = Subjects.find(store.setting(TOPICS)) ?: return
        val ids = db.query("SELECT q.id FROM question q WHERE q.review = 1 AND q.subject = ? AND COALESCE(q.topic, '') = '' ORDER BY q.id", subject.code) { it.long(0) }
        val model = ai.model(Role.FIRST) ?: return
        var done = 0
        for (part in ids.chunked(SORT)) {
            progress = progress.copy(stage = "Sorting by topic", done = done, total = ids.size)
            val list = part.mapNotNull(store::question)
            val found = Answers.parseTopics(subject, ai.ask(model, "sort", Answers.topicPrompt(subject, list.mapIndexed { i, q -> ToSolve(i + 1, q.text, q.options) })))
            db.together { list.forEachIndexed { i, q -> found[i + 1]?.let { db.run("UPDATE question SET topic = ? WHERE id = ?", it, q.id) } } }
            done += part.size; steps++
        }
        store.set(TOPICS, null)
    }
    private val TOPICS = "sort.topics"
    fun topicsOf(subject: String) = store.set(TOPICS, subject)

    /** Files clear cases by their words alone, without any AI. Returns how many. */
    fun sortByWords(): Int = db.together {
        store.questions("WHERE q.subject IS NULL AND q.review <> 2 AND q.kind IN ('mcq', 'written')").count { q -> Subjects.language(q.text, q.options)?.let { db.run("UPDATE question SET subject = ? WHERE id = ?", it, q.id) } != null }
    }

    // ---- one question again ----

    /** The AIs solve a question once more and are not told the stored answer. If most of them do not agree with it, it goes back to the review desk and rests until the person decides. */
    fun verify(id: Long): Verdict {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        if (q.kind != "mcq") throw Refused("Only questions with options can be checked.")
        val old = db.query("SELECT role, model, option, reason, subject, topic, changes FROM vote WHERE question_id = ?", id) { r -> List(7) { i -> if (r.isNull(i)) null else if (i == 2 || i == 6) r.long(i) else r.text(i) } }
        db.run("DELETE FROM vote WHERE question_id = ?", id)
        var last: AiTrouble? = null
        fun attempt(block: () -> Unit) = try { block() } catch (e: AiTrouble) { last = e }
        for (role in listOf(Role.FIRST, Role.SECOND)) ai.model(role)?.let { m -> attempt { vote(role, m, listOf(q), true) } }
        votes(q).let { v -> if (v.values.any { it.option != q.answer } && v[Role.SECOND]?.option != q.answer) (ai.model(Role.JUDGE) ?: ai.model(Role.FIRST)?.takeIf { Role.SECOND !in v })?.let { m -> attempt { closer(m, listOf(q), true) } } }
        val said = votes(q)
        if (said.isEmpty()) {
            db.together { old.forEach { db.run("INSERT OR REPLACE INTO vote(question_id, role, model, option, reason, subject, topic, changes) VALUES(?,?,?,?,?,?,?,?)", id, *it.toTypedArray()) } }
            throw last ?: AiTrouble(Trouble.NO_KEY, "Add an AI key in Settings first.")
        }
        val with = said.values.count { it.option == q.answer }
        // The best of those that answered counts: a weaker one alone must not take back what the person has approved.
        val same = (said[Role.JUDGE] ?: said[Role.SECOND] ?: said[Role.FIRST])!!.option == q.answer
        val day = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH).withZone(java.time.ZoneId.systemDefault()).format(store.now())
        if (same) db.run("UPDATE question SET note = ? WHERE id = ?", "Checked again on $day. $with of ${said.size} AIs give the same answer.", id)
        else db.run("UPDATE question SET review = 0, checked = 1, status = 'NEEDS_REVIEW', note = ? WHERE id = ?", "You asked for a check on $day, and the AIs do not confirm the answer in your bank.", id)
        val names = db.query("SELECT role, model FROM vote WHERE question_id = ?", id) { Role.valueOf(it.text(0)!!) to it.text(1)!! }.toMap()
        return Verdict(same, q.answer, said.entries.sortedBy { it.key }.map { (r, s) -> Triple(names[r].orEmpty(), s.option, s.reason) })
    }

    private fun heading(h: ExamHeading) = buildJsonObject { put("name", h.name); put("post", h.post); put("year", h.year) }
    private fun heading(s: String): ExamHeading? = Reading.jsonIn(s)?.let { Reading.heading(it) }
}
