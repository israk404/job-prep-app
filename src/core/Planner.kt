package com.israk.jobprep.core

import kotlinx.serialization.json.*
import java.util.concurrent.ConcurrentHashMap

/** Finds pages the person already has, before any AI is paid, and tells what reading will cost. */
class Planner(private val store: Store, private val ai: Ai) {
    private val db = store.db

    // Working these out takes a while, so they are kept while the app runs.
    private val pagePrints = ConcurrentHashMap<Long, IntArray>()
    private val questionPrints = ConcurrentHashMap<Long, IntArray>()

    fun forget() { pagePrints.clear(); questionPrints.clear() }
    fun forgetPage(id: Long) { pagePrints.remove(id) }
    fun forgetQuestion(id: Long) { questionPrints.remove(id) }

    private fun print(p: Page) = pagePrints.getOrPut(p.id) { Repeats.fingerprint(p.text) }

    /** The pages of the bank whose questions were all taken, each with its fingerprint. A page of which something was left out proves nothing. */
    private fun donePages(): List<Pair<Long, IntArray>> {
        val ids = db.query("SELECT id FROM page WHERE state IN ('done', 'queue') AND mode <> 'typed' AND omitted IS NULL") { it.long(0) }
        val new = ids.filter { !pagePrints.containsKey(it) }
        if (new.size > 40) db.query("SELECT id, text FROM page WHERE state IN ('done', 'queue') AND mode <> 'typed'") { it.long(0) to it.text(1)!! }.forEach { (id, t) -> pagePrints.getOrPut(id) { Repeats.fingerprint(t) } }
        return ids.map { id -> id to pagePrints.getOrPut(id) { Repeats.fingerprint(db.one("SELECT text FROM page WHERE id = ?", id) { it.text(0) }.orEmpty()) } }
    }

    private fun storedPrints(): List<Pair<Long, IntArray>> {
        val which = "kind IN ('mcq', 'written') AND made = 0"
        fun make(r: Row) { questionPrints[r.long(0)] = Repeats.questionPrint(r.text(1)!!, unpack(r.text(2))) ?: IntArray(0) }
        val ids = db.query("SELECT id FROM question WHERE $which") { it.long(0) }
        val new = ids.filter { !questionPrints.containsKey(it) }
        if (new.size > 60) db.query("SELECT id, text, options FROM question WHERE $which", map = ::make) else new.forEach { id -> db.query("SELECT id, text, options FROM question WHERE id = ?", id, map = ::make) }
        return ids.mapNotNull { id -> questionPrints[id]?.takeIf { it.isNotEmpty() }?.let { id to it } }
    }

    /** What the bank already has of a page. [twin]: the same page waits in the same list. */
    class Match(val verdict: PageMatch, val known: List<Long>, val like: Long?, val twin: Boolean)

    fun match(p: Page, waiting: List<Page> = emptyList()): Match {
        val here = print(p)
        val known = if (here.size < 40) emptyList() else storedPrints().filter { Repeats.isOnPage(it.second, here) }.map { it.first }
        val like = donePages().filter { it.first != p.id }.map { it.first to Repeats.pageScore(here, it.second) }.maxByOrNull { it.second }
        val verdict = Repeats.judge(like?.second ?: 0.0, known.size, questionsIn(p))
        val twin = verdict == PageMatch.NEW && waiting.any { it.id != p.id && Repeats.pageScore(here, print(it)) >= Repeats.SAME_PAGE }
        return Match(verdict, known, like?.first, twin)
    }

    /** Almost nothing is written on this page. */
    fun empty(p: Page) = p.whole && p.mode == "image" && BanglaText.letterCount(p.text) < 80

    /** Decides alone what happens with a page the phone has got ready: a page that is in the bank already waits, and costs nothing until the person wants it. */
    fun judge(p: Page): String {
        val b = store.batch(p.batch)
        val kind = db.one("SELECT kind FROM file WHERE id = ?", p.file) { it.text(0) }
        return when {
            !p.limits -> "queue"
            // A photo was chosen on purpose, so it is always read. In a PDF there are blank pages.
            kind == "pdf" && empty(p) -> "wait"
            // Notes and words may well be wanted from a page whose questions are known.
            b.making || store.wantsAgain(p.file) -> "queue"
            match(p).verdict != PageMatch.NEW -> "wait"
            else -> "queue"
        }
    }

    // ---- how much there is, and what it costs ----

    private val numbered = Regex("(?m)^[^\\p{L}\\p{N}\\n]{0,3}(?:প্রশ্ন\\s*)?[০-৯0-9]{1,3}\\s*[.।)]")

    /** How many questions a text seems to hold. */
    fun questionsIn(text: String): Int = if (BanglaText.letterCount(text) < 80) 0 else maxOf(1, numbered.findAll(text).count(), BanglaText.letterCount(text) / 220)
    private fun questionsIn(p: Page): Int = maxOf(1, questionsIn(p.text))

    /** Of older pages only about a third of one column was read by the phone, so the count is scaled up. */
    private fun guess(p: Page): Int = if (p.whole) questionsIn(p) else Math.round(numbered.findAll(p.text).count() * maxOf(1, p.images) / 0.37).toInt().coerceIn(1, 25)

    /** Dollars for reading [questions] from pages with [images] pictures, or from [letters] of text, and checking them. [make]: a better AI writes them. [write]: they are written questions, which need model answers. */
    fun cost(questions: Int, images: Int, letters: Int, make: Boolean = false, write: Boolean = false): Double {
        fun price(r: Role) = ai.model(r)?.let(ai::price)
        val maker = ai.makers().firstOrNull(); val best = maker?.let(ai::price); val other = listOfNotNull(ai.model(Role.SECOND), ai.model(Role.FIRST)).firstOrNull { it.base != maker?.base }?.let(ai::price) ?: best
        val solve = price(Role.FIRST); val pictures = images * 1120L + 900; val source = if (images == 0) letters / 2 + 800L else pictures
        if (write) return (price(Role.READ)?.cost(source, questions * 90L) ?: 0.0) + (best?.cost(questions * 200L + 700, questions * 650L) ?: 0.0) + (other?.cost(questions * 600L + 900, questions * 120L) ?: 0.0)
        // What has to be made needs some thinking first.
        return ((if (make) best else price(Role.READ))?.cost(source, questions * (if (make) 200L else 130L)) ?: 0.0) + (price(Role.LOOK)?.cost(pictures, questions * 20L)?.takeIf { images > 0 } ?: 0.0) +
            (solve?.cost(questions * 150L, questions * 60L) ?: 0.0) * 2 + (price(Role.SECOND)?.cost(questions * 90L, questions * 50L) ?: 0.0)
    }

    private fun about() = ai.model(Role.READ)?.let(ai::price)

    fun estimate(questions: Int, images: Int, letters: Int, make: Boolean, write: Boolean) = buildJsonObject { put("cost", cost(questions, images, letters, make, write)); put("free", about()?.input == 0.0); put("hasKey", about() != null); put("spent", ai.spentThisMonth()); put("limit", ai.monthlyLimit()) }

    /** The pages that were left out for now, and why. */
    fun plan(title: (ExamHeading) -> String): JsonElement {
        val wait = store.pages("state = 'wait' ORDER BY id")
        val names = HashMap<Long, String>()
        return buildJsonObject {
            putJsonArray("pages") {
                wait.forEachIndexed { i, p ->
                    val m = match(p, wait.subList(0, i)); val n = guess(p)
                    addJsonObject {
                        put("id", p.id); put("no", p.no); put("part", p.part); put("mode", p.mode); put("images", p.images); put("file", names.getOrPut(p.file) { db.one("SELECT name FROM file WHERE id = ?", p.file) { it.text(0) }.orEmpty() })
                        put("questions", n); put("cost", cost(n, if (p.mode == "image") p.images else 0, p.text.length)); put("empty", empty(p))
                        if (m.verdict != PageMatch.NEW || m.twin) putJsonObject("match") {
                            put("same", m.twin || m.verdict == PageMatch.SAME); put("twin", m.twin); put("known", m.known.size)
                            put("where", m.known.takeIf { it.isNotEmpty() }?.let { commonExam(it, title) } ?: m.like?.let { where(it, title) }.orEmpty())
                        }
                    }
                }
            }
            put("free", about()?.input == 0.0); put("spent", ai.spentThisMonth()); put("limit", ai.monthlyLimit()); put("hasKey", about() != null)
        }
    }

    private fun where(page: Long, title: (ExamHeading) -> String): String =
        db.one("SELECT e.name, e.post, e.year FROM seen s JOIN exam e ON e.id = s.exam_id WHERE s.page_id = ? AND e.named = 1 LIMIT 1", page) { title(ExamHeading(it.text(0)!!, it.text(1), it.intOrNull(2))) }
            ?: db.one("SELECT f.name FROM file f JOIN page p ON p.file_id = f.id WHERE p.id = ?", page) { it.text(0) }.orEmpty()

    /** The exam most of these questions came from. */
    private fun commonExam(ids: List<Long>, title: (ExamHeading) -> String): String? = ids.flatMap { id ->
        db.query("SELECT e.name, e.post, e.year FROM seen s JOIN exam e ON e.id = s.exam_id WHERE s.question_id = ? AND e.named = 1", id) { title(ExamHeading(it.text(0)!!, it.text(1), it.intOrNull(2))) }
    }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
}
